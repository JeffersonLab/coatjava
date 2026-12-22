package org.jlab.rec.ahdc.KalmanFilter;

import static org.junit.Assert.*;

import java.util.ArrayList;
import org.apache.commons.math3.linear.ArrayRealVector;
import org.apache.commons.math3.linear.MatrixUtils;
import org.apache.commons.math3.linear.RealVector;
import org.jlab.clas.pdg.PDGDatabase;
import org.jlab.geom.base.ConstantProvider;
import org.jlab.geom.detector.alert.AHDC.AlertDCDetector;
import org.jlab.geom.detector.alert.AHDC.AlertDCFactory;
import org.jlab.geom.prim.Line3D;
import org.jlab.geom.prim.Point3D;
import org.jlab.rec.ahdc.Hit.Hit;
import org.jlab.rec.alert.AlertTier1;
import org.jlab.rec.alert.Track.Track;
import org.jlab.rec.alert.Track.TrackCandidate;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** The high-occupancy fit (fitV2, wire seed, DAF, range-out retry) on proton tracks simulated without noise in the AHDC geometry. */
public class HighOccupancyFitTest {

    private static final int[] LAYERS = {11, 21, 22, 31, 32, 41, 42, 51};
    private static final double FIELD = -50; // kG, the sign of the run-group-L data

    private static final ConstantProvider ZERO_CP = new ConstantProvider() {
        @Override public boolean hasConstant(String name) { return false; }
        @Override public int length(String name) { return 0; }
        @Override public double getDouble(String name, int row) { return 0.0; }
        @Override public int getInteger(String name, int row) { return 0; }
    };

    private final AlertDCDetector ahdc = new AlertDCFactory().createDetectorCLAS(ZERO_CP);

    @Before
    public void tier1On() {
        AlertTier1.set(true);
    }

    @After
    public void restoreTier1() {
        AlertTier1.set(false);
    }

    private static RungeKutta4 rk4(double field) {
        return new RungeKutta4(PDGDatabase.getParticleById(2212), 6, new double[] {0, 0, field / 10 * 0.001});
    }

    /** One hit per layer on the wire nearest to the trajectory of a proton from (0, 0, z), with its exact distance. */
    private ArrayList<Hit> hits(double p, double theta, double phi, double z, double field) {
        double[] best = new double[LAYERS.length];
        java.util.Arrays.fill(best, 1e9);
        int[] wire = new int[LAYERS.length];
        Stepper s = new Stepper(new double[] {1e-3, 0, z, p * Math.sin(theta) * Math.cos(phi), p * Math.sin(theta) * Math.sin(phi), p * Math.cos(theta)});
        s.initialize(true);
        s.h = 0.05;
        RungeKutta4 rk = rk4(field);
        var materials = MaterialMap.generateMaterials();
        while (s.r() < 72) {
            s.material = materials.get(s.r() < 3 ? "deuteriumGas" : "BONuS12Gas");
            rk.doOneStep(s);
            Point3D at = new Point3D(s.y[0], s.y[1], s.y[2]);
            for (int l = 0; l < LAYERS.length; l++) {
                var layer = ahdc.getSector(1).getSuperlayer(LAYERS[l] / 10).getLayer(LAYERS[l] % 10);
                Point3D m = layer.getComponent(1).getLine().midpoint();
                if (Math.abs(Math.hypot(m.x(), m.y()) - s.r()) > 6) continue;
                for (int w = 1; w <= layer.getNumComponents(); w++) {
                    double d = layer.getComponent(w).getLine().distance(at).length();
                    if (d < best[l]) { best[l] = d; wire[l] = w; }
                }
            }
        }
        ArrayList<Hit> out = new ArrayList<>();
        for (int l = 0; l < LAYERS.length; l++) {
            Hit h = new Hit(l + 1, LAYERS[l] / 10, LAYERS[l] % 10, wire[l], best[l], 500, 100);
            h.setWirePosition(ahdc);
            out.add(h);
        }
        return out;
    }

    /** beam hit at (0, 0, z) with the z error of a Forward Detector electron. */
    private static Track track(ArrayList<Hit> hits, double z) {
        Track t = new Track(new TrackCandidate(hits));
        t.set_trackId(1);
        t.setPositionAndMomentumVec(new double[] {0, 0, z, 150, 0, 0});
        RadialKFHit beam = new RadialKFHit(0, 0, z);
        beam.setCenter(0, 0);
        beam.setMeasurementNoise(MatrixUtils.createRealDiagonalMatrix(new double[] {0.09, 1e10, 64}));
        t.setBeamlineHit(beam);
        return t;
    }

    private static KalmanFilter filter() {
        return new KalmanFilter(PDGDatabase.getParticleById(2212), 25);
    }

    private static double p(Track t) {
        return Math.sqrt(t.get_px() * t.get_px() + t.get_py() * t.get_py() + t.get_pz() * t.get_pz());
    }

    private static Track fit(Track t, double field) {
        ArrayList<Track> l = new ArrayList<>();
        l.add(t);
        filter().propagation(l, field, false);
        return t;
    }

    private static double median(ArrayList<Double> v) {
        v.sort(null);
        return v.get(v.size() / 2);
    }

    /**
     * Median over the azimuth. A single track can end on the wrong side of a wire, because the hits measure only distances, so
     * the test is on the median.
     */
    @Test
    public void fitFindsTheMomentumForBothFieldSigns() {
        for (double field : new double[] {FIELD, -FIELD}) {
            ArrayList<Double> ratio = new ArrayList<>(), dphi = new ArrayList<>();
            for (int i = 0; i < 15; i++) {
                double phi = -3 + 0.4 * i;
                Track t = fit(track(hits(200, 1.4, phi, 20, field), 20), field);
                assertFalse(t.is_kfFailed());
                ratio.add(p(t) / 200);
                dphi.add(Math.abs(Math.IEEEremainder(Math.atan2(t.get_py(), t.get_px()) - phi, 2 * Math.PI)));
                assertEquals(8 + 2 - 5, t.get_fit_ndf()); // 8 hits, beamline r and z, 5 parameters
                assertTrue(t.get_fit_chi2() >= 0 && t.get_fit_chi2() < 5);
            }
            assertEquals("field " + field, 1, median(ratio), 0.06);
            assertTrue(median(dphi) < 0.05);
        }
    }

    @Test
    public void wireSeedFindsDirectionAndCurvature() {
        for (double field : new double[] {FIELD, -FIELD}) {
            ArrayList<Double> pt = new ArrayList<>(), dphi = new ArrayList<>();
            for (int i = 0; i < 15; i++) {
                double phi = -3 + 0.4 * i;
                RealVector s = filter().wireSeed(hits(200, 1.4, phi, 20, field), field);
                pt.add(Math.hypot(s.getEntry(3), s.getEntry(4)));
                dphi.add(Math.abs(Math.IEEEremainder(Math.atan2(s.getEntry(4), s.getEntry(3)) - phi, 2 * Math.PI)));
            }
            assertEquals("field " + field, 200, median(pt), 50);
            assertTrue(median(dphi) < 0.1);
        }
    }

    /** For most azimuths a hit four wires off the track gets no weight and is not counted; the median momentum does not move. */
    @Test
    public void dafRemovesAnOutlier() {
        ArrayList<Double> ratio = new ArrayList<>();
        int removed = 0;
        for (int i = 0; i < 15; i++) {
            ArrayList<Hit> hits = hits(200, 1.4, -3 + 0.4 * i, 20, FIELD);
            Hit old = hits.get(3);
            int wire = old.getWireId() > 20 ? old.getWireId() - 4 : old.getWireId() + 4;
            Hit bad = new Hit(4, old.getSuperLayerId(), old.getLayerId(), wire, old.getDoca(), 500, 100);
            bad.setWirePosition(ahdc);
            hits.set(3, bad);
            Track t = fit(track(hits, 20), FIELD);
            assertFalse(t.is_kfFailed());
            if (bad.getDafWeight() < 0.05 && t.get_fit_ndf() == 8 + 2 - 5 - 1) removed++;
            ratio.add(p(t) / 200);
        }
        assertTrue("removed " + removed + " of 15", removed >= 8);
        assertEquals(1, median(ratio), 0.1);
    }

    /** A start momentum with which the proton stops in the gas is raised until it reaches the outer hits; a much too low one fails. */
    @Test
    public void rangeOutIsRetriedWithMoreMomentum() throws Exception {
        ArrayList<Hit> hits = hits(200, 1.4, 2.6, 20, FIELD);
        double lost = 0; // highest start momentum, in steps of 2 MeV, with which the plain forward pass stops
        for (double q = 20; q < 120; q += 2) if (stops(state(q, 1.4, 2.6, 20), hits)) lost = q;
        assertTrue("a slow proton stops in the gas", lost > 20);

        Track t = track(hits, 20);
        KFitter f = filter().fitV2(t, state(lost, 1.4, 2.6, 20), hits, t.getBeamlineHit(), new Propagator(rk4(FIELD)));
        assertEquals(200, f.getStateEstimationVector().getSubVector(3, 3).getNorm(), 30);
        try {
            filter().fitV2(t, state(5, 1.4, 2.6, 20), hits, t.getBeamlineHit(), new Propagator(rk4(FIELD)));
            fail("5 MeV is out of reach of the retries");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage(), e.getMessage().startsWith("range-out"));
        }
    }

    private static RealVector state(double p, double theta, double phi, double z) {
        return new ArrayRealVector(new double[] {0, 0, z, p * Math.sin(theta) * Math.cos(phi), p * Math.sin(theta) * Math.sin(phi), p * Math.cos(theta)});
    }

    private static boolean stops(RealVector start, ArrayList<Hit> hits) throws Exception {
        KFitter f = new KFitter(start, MatrixUtils.createRealDiagonalMatrix(new double[] {50, 50, 900, 100, 100, 900}),
                new Propagator(rk4(FIELD)), MaterialMap.generateMaterials());
        try {
            for (Hit h : hits) {
                f.predict(h, true);
                f.correct(h);
            }
            return false;
        } catch (IllegalStateException e) {
            return e.getMessage().startsWith("range-out");
        }
    }

    /** A failed first pass leaves the track invalid with NaN residuals, and the second pass can still fit it. */
    @Test
    public void secondPassRecoversATrackThatFailedTheFirst() {
        ArrayList<Hit> hits = hits(200, 1.4, 2.6, 20, FIELD);
        boolean[] broken = {true};
        Hit h0 = hits.get(0);
        Hit unstable = new Hit(1, 1, 1, h0.getWireId(), h0.getDoca(), 500, 100) {
            @Override
            public Line3D getLine() {
                if (broken[0]) throw new IllegalStateException("test");
                return super.getLine();
            }
        };
        unstable.setWirePosition(ahdc);
        hits.set(0, unstable);
        Track t = track(hits, 20);
        t.setPositionAndMomentumVec(state(250, 1.4, 2.6, 20).toArray());
        ArrayList<Track> l = new ArrayList<>();
        l.add(t);
        KalmanFilter kf = filter();
        kf.propagation(l, FIELD, false);
        assertTrue(t.is_kfFailed());
        for (Hit h : t.getHits()) assertTrue(Double.isNaN(h.getResidual()) && Double.isNaN(h.getResidual_LR()));
        assertEquals("the seed is kept", 250, p(t), 1e-9);

        broken[0] = false;
        kf.propagation(l, FIELD, false);
        assertFalse(t.is_kfFailed());
        assertEquals(200, p(t), 30);
    }

    /** A failure after the converged fit, in the propagation that fills residuals and path, invalidates the track. */
    @Test
    public void failedPostFitPropagationInvalidatesTheTrack() {
        ArrayList<Hit> hits = hits(300, 1.4, 0.4, 20, FIELD);
        Hit h7 = hits.get(7);
        Hit noResidual = new Hit(8, 5, 1, h7.getWireId(), h7.getDoca(), 500, 100) {
            @Override
            public void setResidual(double r) {
                if (!Double.isNaN(r)) throw new IllegalStateException("test");
                super.setResidual(r);
            }
        };
        noResidual.setWirePosition(ahdc);
        hits.set(7, noResidual);
        Track t = fit(track(hits, 20), FIELD);
        assertTrue(t.is_kfFailed());
        for (Hit h : t.getHits()) assertTrue(Double.isNaN(h.getResidual()));
    }

    /** chi2 keeps its definition of the stock fit: squared residuals over the hit variance, per n - 3. */
    @Test
    public void chi2ColumnKeepsItsDefinition() {
        Track t = fit(track(hits(300, 1.4, 0.4, 20, FIELD), 20), FIELD);
        double sum = 0;
        for (Hit h : t.getHits()) sum += h.getResidual() * h.getResidual() / h.getDocaVariance();
        assertEquals(sum / (t.getHits().size() - 3), t.get_chi2(), 1e-12);
    }
}
