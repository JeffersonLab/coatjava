package org.jlab.rec.ahdc.Banks;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import org.apache.commons.math3.linear.ArrayRealVector;
import org.apache.commons.math3.linear.MatrixUtils;
import org.apache.commons.math3.linear.RealMatrix;
import org.apache.commons.math3.linear.RealVector;
import org.jlab.analysis.physics.TestEvent;
import org.jlab.clas.pdg.PDGDatabase;
import org.jlab.clas.tracking.kalmanfilter.Material;
import org.jlab.detector.base.DetectorType;
import org.jlab.geom.prim.Line3D;
import org.jlab.geom.prim.Point3D;
import org.jlab.io.base.DataBank;
import org.jlab.io.base.DataEvent;
import org.jlab.io.hipo.HipoDataEvent;
import org.jlab.rec.ahdc.Hit.Hit;
import org.jlab.rec.ahdc.KalmanFilter.KFHit;
import org.jlab.rec.ahdc.KalmanFilter.KFitter;
import org.jlab.rec.ahdc.KalmanFilter.MaterialMap;
import org.jlab.rec.ahdc.KalmanFilter.Propagator;
import org.jlab.rec.ahdc.KalmanFilter.RungeKutta4;
import org.jlab.rec.ahdc.KalmanFilter.Stepper;
import org.jlab.rec.alert.AlertTier1;
import org.jlab.rec.alert.Track.Track;
import org.jlab.rec.alert.Track.TrackCandidate;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import static org.junit.Assert.*;

/** Regression tests for 0-NaN KF bank filtering and KFitter degenerate-step checks. */
public class RecoBankWriterTest {

    private static String previousClas12Dir;

    @BeforeClass
    public static void setResourcePath() {
        previousClas12Dir = System.getProperty("CLAS12DIR");
        if (previousClas12Dir == null) {
            if (new File("../../etc/bankdefs/hipo4").isDirectory()) {
                System.setProperty("CLAS12DIR", "../../");
            } else if (new File("etc/bankdefs/hipo4").isDirectory()) {
                System.setProperty("CLAS12DIR", ".");
            }
        }
    }

    @AfterClass
    public static void restoreResourcePath() {
        if (previousClas12Dir == null) {
            System.clearProperty("CLAS12DIR");
        } else {
            System.setProperty("CLAS12DIR", previousClas12Dir);
        }
    }

    private static DataEvent emptyEvent() {
        HipoDataEvent ev = TestEvent.get(DetectorType.ATOF);
        ev.removeBanks(ev.getBankList());
        return ev;
    }

    private static Track validKfTrack(int id, double chi2) {
        Track t = new Track(new TrackCandidate(new ArrayList<Hit>()));
        t.set_trackId(id);
        t.setPositionAndMomentumVec(new double[]{0.5, -0.3, 12.0, 120.0, 90.0, 60.0});
        t.set_chi2(chi2);
        t.set_path(45.0);
        t.set_p_drift(160.0);
        t.set_sum_residuals(0.15);
        return t;
    }

    private static Track failedKfTrack(int id) {
        Track t = new Track(new TrackCandidate(new ArrayList<Hit>()));
        t.set_trackId(id);
        t.setPositionAndMomentumVec(new double[]{Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN});
        t.set_kfFailed(true);
        return t;
    }

    private static void assertAllKfBankRowsFiniteAndPositiveP(DataBank bank) {
        String[] floatCols = {
            "x", "y", "z", "px", "py", "pz", "path", "dEdx", "p_drift", "chi2", "sum_residuals"
        };
        for (int r = 0; r < bank.rows(); r++) {
            for (String col : floatCols) {
                if (bank.getDescriptor().hasEntry(col)) {
                    float v = bank.getFloat(col, r);
                    assertTrue("Non-finite " + col + " at row " + r + ": " + v, Float.isFinite(v));
                }
            }
            float px = bank.getFloat("px", r);
            float py = bank.getFloat("py", r);
            float pz = bank.getFloat("pz", r);
            double p = Math.sqrt(px * px + py * py + pz * pz);
            assertTrue("Zero/degenerate momentum at row " + r + ": p=" + p, p > 1e-9);
        }
    }

    private static Track track(int id, double chi2) {
        Track t = new Track(new TrackCandidate(new ArrayList<Hit>()));
        t.set_trackId(id);
        t.set_chi2(chi2);
        return t;
    }

    /** With the tier-1 switch, a track list holding a null entry gives one AHDC::track row per non-null track. */
    @Test
    public void trackBankHasNoUnwrittenRow() {
        AlertTier1.set(true);
        try {
            ArrayList<Track> l = new ArrayList<>();
            l.add(track(1, 1.5));
            l.add(null);
            l.add(track(3, 3.5));
            DataBank b = new RecoBankWriter().fillAHDCTrackBank(emptyEvent(), l);
            assertEquals(2, b.rows());
            assertEquals(1, b.getInt("trackid", 0));
            assertEquals(3, b.getInt("trackid", 1));
            assertEquals(3.5f, b.getFloat("chi2", 1), 1e-6);
        } finally {
            AlertTier1.set(false);
        }
    }

    /** AHDC::kffit and AHDC::kfhits have the rows of AHDC::kftrack and their hits; AHDC::kftrack.chi2 keeps its own value. */
    @Test
    public void fitBanksFollowTheTrackBank() {
        Hit h = new Hit(12, 1, 1, 1, 1.0, 100.0, 50.0);
        h.setDafWeights(0.5, 0.25);
        ArrayList<Hit> hits = new ArrayList<>();
        hits.add(h);
        Track t = new Track(new TrackCandidate(hits));
        t.set_trackId(4);
        t.setPositionAndMomentumVec(new double[]{0.5, -0.3, 12.0, 120.0, 90.0, 60.0});
        t.set_chi2(1.5);
        t.set_fit_chi2(7.5);
        t.set_fit_ndf(5);
        ArrayList<Track> l = new ArrayList<>();
        l.add(failedKfTrack(3));
        l.add(t);
        ArrayList<Hit> two = new ArrayList<>();
        two.add(new Hit(20, 1, 1, 2, 1.0, 100.0, 50.0));
        two.add(new Hit(21, 1, 1, 3, 1.0, 100.0, 50.0));
        Track u = new Track(new TrackCandidate(two));
        u.set_trackId(6);
        u.setPositionAndMomentumVec(new double[]{0.5, -0.3, 12.0, 90.0, 120.0, 60.0});
        u.set_fit_chi2(2.5);
        l.add(u);
        DataEvent ev = emptyEvent();
        DataBank kf = new RecoBankWriter().fillAHDCKFTrackBank(ev, l);
        DataBank[] b = new RecoBankWriter().fillKFFitBanks(ev, l);
        assertEquals(2, b.length);
        assertEquals(kf.rows(), b[0].rows());
        assertEquals(1.5f, kf.getFloat("chi2", 0), 0);
        assertEquals(4, b[0].getInt("trackid", 0));
        assertEquals(7.5f, b[0].getFloat("chi2", 0), 0);
        assertEquals(5, b[0].getInt("ndf", 0));
        for (int i = 0; i < 2; i++) assertEquals(kf.getInt("trackid", i), b[0].getInt("trackid", i));
        assertEquals(2.5f, b[0].getFloat("chi2", 1), 0);
        assertEquals(3, b[1].rows());
        for (int i = 1; i < 3; i++) {
            assertEquals(19 + i, b[1].getShort("id", i));
            assertEquals(6, b[1].getInt("trackid", i));
            assertEquals(1f, b[1].getFloat("weight", i), 0);
        }
        assertEquals(12, b[1].getShort("id", 0));
        assertEquals(4, b[1].getInt("trackid", 0));
        assertEquals(0.75f, b[1].getFloat("weight", 0), 0);
        l.remove(t);
        l.remove(u);
        assertEquals(0, new RecoBankWriter().fillKFFitBanks(ev, l).length);
    }

    @Test
    public void kfTrackBankHasNoUnwrittenRow() {
        ArrayList<Track> l = new ArrayList<>();
        l.add(validKfTrack(1, 1.5));
        l.add(null);
        l.add(validKfTrack(3, 3.5));

        DataBank b = new RecoBankWriter().fillAHDCKFTrackBank(emptyEvent(), l);
        assertNotNull(b);
        assertEquals(2, b.rows());
        assertEquals(1, b.getInt("trackid", 0));
        assertEquals(3, b.getInt("trackid", 1));
        assertEquals(1.5f, b.getFloat("chi2", 0), 1e-6);
        assertEquals(3.5f, b.getFloat("chi2", 1), 1e-6);
        assertAllKfBankRowsFiniteAndPositiveP(b);
    }

    @Test
    public void kfTrackBankKeepsFewHitTracksAndDropsFailedFits() {
        ArrayList<Track> l = new ArrayList<>();
        l.add(validKfTrack(1, -0.4));                     // n_hits < 3: chi2/(n_hits-3) < 0
        l.add(validKfTrack(2, Double.POSITIVE_INFINITY)); // n_hits = 3: chi2/0
        Track failed = validKfTrack(3, 1.0);              // finite state, but the fit threw
        failed.set_kfFailed(true);
        l.add(failed);

        DataBank b = new RecoBankWriter().fillAHDCKFTrackBank(emptyEvent(), l);
        assertNotNull(b);
        assertEquals(2, b.rows());
        assertEquals(1, b.getInt("trackid", 0));
        assertEquals(2, b.getInt("trackid", 1));
    }

    @Test
    public void test_kf_zero_nan() {
        RecoBankWriter writer = new RecoBankWriter();
        RealMatrix id6 = MatrixUtils.createRealIdentityMatrix(6);

        // 1. All-failed list -> fillAHDCKFTrackBank returns null
        Track nanCovTrack = validKfTrack(10, 2.0);
        RealMatrix badCov = MatrixUtils.createRealIdentityMatrix(6);
        badCov.setEntry(3, 3, Double.NaN);
        nanCovTrack.setErrorCovarianceMatrix(badCov);

        Track zeroPTrack = validKfTrack(11, 2.0);
        zeroPTrack.setPositionAndMomentumVec(new double[]{0.0, 0.0, 0.0, 0.0, 0.0, 0.0});

        Track flaggedTrack = validKfTrack(13, 2.0); // finite, but its fit threw
        flaggedTrack.set_kfFailed(true);
        Track nanDriftTrack = validKfTrack(14, 2.0);
        nanDriftTrack.set_p_drift(Double.NaN);

        ArrayList<Track> allFailed = new ArrayList<>();
        allFailed.add(null);
        allFailed.add(failedKfTrack(9));
        allFailed.add(nanCovTrack);
        allFailed.add(zeroPTrack);
        allFailed.add(flaggedTrack);
        allFailed.add(nanDriftTrack);

        DataEvent evAllFail = emptyEvent();
        assertNull(writer.fillAHDCKFTrackBank(evAllFail, allFailed));
        assertFalse(evAllFail.hasBank("AHDC::kftrack"));

        // 2. Mixed list -> omits all failed tracks, retains only valid tracks with 0 NaNs and 0 zero-p rows
        ArrayList<Track> mixed = new ArrayList<>(allFailed);
        mixed.add(1, validKfTrack(20, 1.25));
        mixed.add(validKfTrack(21, 2.75));
        DataEvent evMixed = emptyEvent();
        DataBank mixedBank = writer.fillAHDCKFTrackBank(evMixed, mixed);
        assertNotNull(mixedBank);
        assertEquals(2, mixedBank.rows());
        assertEquals(20, mixedBank.getInt("trackid", 0));
        assertEquals(21, mixedBank.getInt("trackid", 1));
        assertAllKfBankRowsFiniteAndPositiveP(mixedBank);

        // 3. KFitter degenerate / zero-p / NaN inputs fail cleanly without NaN explosion
        HashMap<String, Material> materials = MaterialMap.generateMaterials();
        Propagator prop = new Propagator(new RungeKutta4(PDGDatabase.getParticleById(2212), 6, new double[]{0.0, 0.0, -0.005}));
        Hit wireHit = new Hit(1, 1, 1, 1, 1.0, 100.0, 50.0) {
            private final Line3D line = new Line3D(32.0, 0.0, -150.0, 32.0, 0.0, 150.0);
            @Override public Line3D getLine() { return line; }
            @Override public double distance(Point3D point3D) { return line.distance(point3D).length(); }
        };

        // 3a. Zero momentum in predict
        RealVector zeroState = new ArrayRealVector(new double[]{1.0, 0.0, 0.0, 0.0, 0.0, 0.0});
        KFitter zeroPred = new KFitter(zeroState, id6.copy(), prop, materials);
        try {
            zeroPred.predict(wireHit, true);
            fail("Expected KFitter.predict to reject zero momentum");
        } catch (IllegalStateException expected) {
            assertFalse(Double.isNaN(zeroPred.chi2));
        } catch (Exception unexpected) {
            fail("Unexpected checked exception: " + unexpected);
        }

        // 3b. Tiny momentum causing beta2 <= 0 in predict after propagation
        RungeKutta4 rk4 = new RungeKutta4(PDGDatabase.getParticleById(2212), 6, new double[]{0.0, 0.0, -0.005});
        Propagator betaZeroProp = new Propagator(rk4) {
            @Override
            public RealVector f(Stepper stepper, KFHit hit, HashMap<String, Material> map) {
                stepper.s = 1.0;
                stepper.material = map.get("BONuS12Gas");
                stepper.y = new double[]{32.0, 0.0, 0.0, 1e-7, 0.0, 0.0};
                return new ArrayRealVector(stepper.y);
            }
        };
        RealVector tinyPState = new ArrayRealVector(new double[]{1.0, 0.0, 0.0, 1e-7, 0.0, 0.0});
        KFitter tinyPred = new KFitter(tinyPState, id6.copy(), betaZeroProp, materials);
        try {
            tinyPred.predict(wireHit, true);
            fail("Expected KFitter.predict to reject tiny momentum / beta2 <= 0");
        } catch (IllegalStateException expected) {
            for (int i = 0; i < 6; i++) {
                assertTrue(Double.isFinite(tinyPred.getStateEstimationVector().getEntry(i)));
            }
        } catch (Exception unexpected) {
            fail("Unexpected checked exception: " + unexpected);
        }

        // 3c. NaN state in predict
        RealVector nanState = new ArrayRealVector(new double[]{1.0, 0.0, 0.0, Double.NaN, 0.0, 100.0});
        KFitter nanPred = new KFitter(nanState, id6.copy(), prop, materials);
        try {
            nanPred.predict(wireHit, true);
            fail("Expected KFitter.predict to reject non-finite state");
        } catch (IllegalStateException expected) {
            assertFalse(Double.isNaN(nanPred.chi2));
        } catch (Exception unexpected) {
            fail("Unexpected checked exception: " + unexpected);
        }

        // 3d. NaN covariance and zero momentum in correct
        RealVector validState = new ArrayRealVector(new double[]{30.0, 0.0, 0.0, 100.0, 0.0, 100.0});
        KFitter nanCovFitter = new KFitter(validState, badCov, prop, materials);
        try {
            nanCovFitter.correct(wireHit);
            fail("Expected KFitter.correct to reject NaN covariance");
        } catch (IllegalStateException expected) {
            assertFalse(Double.isNaN(nanCovFitter.chi2));
        }

        KFitter zeroCorrect = new KFitter(zeroState, id6.copy(), prop, materials);
        try {
            zeroCorrect.correct(wireHit);
            fail("Expected KFitter.correct to reject zero momentum");
        } catch (IllegalStateException expected) {
            assertFalse(Double.isNaN(zeroCorrect.chi2));
        }
    }
}
