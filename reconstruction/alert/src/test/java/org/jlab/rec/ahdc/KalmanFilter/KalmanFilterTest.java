package org.jlab.rec.ahdc.KalmanFilter;

import java.util.ArrayList;
import org.apache.commons.math3.linear.MatrixUtils;
import org.jlab.clas.pdg.PDGDatabase;
import org.jlab.geom.base.ConstantProvider;
import org.jlab.geom.detector.alert.ATOF.AlertTOFDetector;
import org.jlab.geom.detector.alert.ATOF.AlertTOFFactory;
import org.jlab.rec.ahdc.Hit.Hit;
import org.jlab.rec.alert.Track.Track;
import org.jlab.rec.alert.Track.TrackCandidate;
import org.junit.Test;

import static org.junit.Assert.*;

/** A track whose fit throws is invalidated and does not stop the fit of the following tracks. */
public class KalmanFilterTest {

    private static Track beamlineOnlyTrack(int id, double px, double py, double pz) {
        Track t = new Track(new TrackCandidate(new ArrayList<Hit>()));
        t.set_trackId(id);
        t.setPositionAndMomentumVec(new double[]{0.0, 0.0, 0.0, px, py, pz});
        t.set_chi2(99.0);
        RadialKFHit beam = new RadialKFHit(0.0, 0.0, 0.0);
        beam.setMeasurementNoise(MatrixUtils.createRealIdentityMatrix(3));
        t.setBeamlineHit(beam);
        return t;
    }

    @Test
    public void failedTrackIsInvalidatedAndLaterTracksAreStillFitted() {
        Track failing = beamlineOnlyTrack(1, 0.0, 0.0, 0.0); // zero momentum: KFitter rejects it
        Hit failingHit = new Hit(1, 1, 1, 1, 1.0, 100.0, 50.0);
        failing.getHits().add(failingHit);
        Track good = beamlineOnlyTrack(2, 100.0, 0.0, 100.0);

        ArrayList<Track> tracks = new ArrayList<>();
        tracks.add(failing);
        tracks.add(good);
        new KalmanFilter(PDGDatabase.getParticleById(2212), 1).propagation(tracks, 50.0, false);

        assertTrue(failing.is_kfFailed());
        assertTrue(Double.isNaN(failingHit.getResidual())); // hits of a failed fit are unfitted, not 0.0
        assertFalse(good.is_kfFailed());
        assertNotEquals(99.0, good.get_chi2(), 0.0);
    }

    @Test
    public void failedAtofProjectionKeepsTheConvergedFit() {
        Track track = beamlineOnlyTrack(1, 100.0, 0.0, 100.0);

        KalmanFilter kf = new KalmanFilter(PDGDatabase.getParticleById(2212), 1);
        kf.set_ATOF_detector(new AlertTOFDetector() { }); // no sectors: the projection throws
        ArrayList<Track> tracks = new ArrayList<>();
        tracks.add(track);
        kf.propagation(tracks, 50.0, false);

        assertFalse(track.is_kfFailed());
        assertNotEquals(99.0, track.get_chi2(), 0.0); // the fit completed and filled its result
        assertEquals(0, track.get_ATOF_region());
        assertNull(track.get_ATOF_S1_stepper());
    }

    private static final ConstantProvider ZERO_CP = new ConstantProvider() {
        @Override public boolean hasConstant(String name) { return false; }
        @Override public int length(String name) { return 0; }
        @Override public double getDouble(String name, int row) { return 0.0; }
        @Override public int getInteger(String name, int row) { return 0; }
    };

    /** Two passes on one track, as the engine does: a second pass that fails keeps nothing of the ATOF projection of the first. */
    @Test
    public void failedSecondPassDropsTheAtofProjectionOfTheFirst() {
        for (boolean fitFails : new boolean[] {false, true}) { // the projection alone fails, or the fit
            Track track = beamlineOnlyTrack(1, 300.0, 0.0, 0.0);
            ArrayList<Track> tracks = new ArrayList<>();
            tracks.add(track);
            KalmanFilter kf = new KalmanFilter(PDGDatabase.getParticleById(2212), 1);
            kf.set_ATOF_detector(new AlertTOFFactory().createDetectorCLAS(ZERO_CP));
            kf.propagation(tracks, 50.0, false);
            assertEquals(3, track.get_ATOF_region());
            assertNotNull(track.get_ATOF_S3_stepper());

            if (fitFails) {
                track.setPositionAndMomentumVec(new double[6]); // zero momentum: KFitter rejects it
                track.getHits().add(new Hit(1, 1, 1, 1, 1.0, 100.0, 50.0));
            } else {
                kf.set_ATOF_detector(new AlertTOFDetector() { });
            }
            kf.propagation(tracks, 50.0, false);
            assertEquals(fitFails, track.is_kfFailed());
            assertEquals(0, track.get_ATOF_region());
            assertNull(track.get_ATOF_S1_stepper());
            assertNull(track.get_ATOF_S2_stepper());
            assertNull(track.get_ATOF_S3_stepper());
        }
    }
}
