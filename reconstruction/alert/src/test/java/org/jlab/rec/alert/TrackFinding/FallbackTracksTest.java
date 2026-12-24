package org.jlab.rec.alert.TrackFinding;

import static org.junit.Assert.*;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import org.jlab.analysis.physics.TestEvent;
import org.jlab.detector.base.DetectorType;
import org.jlab.io.base.DataBank;
import org.jlab.io.hipo.HipoDataEvent;
import org.jlab.rec.ahdc.AHDCCluster.AHDCCluster;
import org.jlab.rec.ahdc.Hit.Hit;
import org.jlab.rec.ahdc.PreCluster.PreCluster;
import org.jlab.rec.alert.Track.Track;
import org.jlab.rec.alert.Track.TrackCandidate;
import org.jlab.rec.ahdc.Banks.RecoBankWriter;
import org.junit.Test;

/** Selection of the tracks of the classical fallback finder in GNNTrackFinder, and their mark in AHDC::track. */
public class FallbackTracksTest {

    private static List<Hit> hits(int first, int n) {
        List<Hit> l = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Hit h = new Hit(first + i, 1 + i % 5, 1, first + i, 1.0, 500, 100);
            h.setUse(true); // as left by the GNN
            l.add(h);
        }
        return l;
    }

    /** A candidate with one cluster per hit. */
    private static TrackCandidate candidate(List<Hit> hits) {
        ArrayList<AHDCCluster> clusters = new ArrayList<>();
        for (Hit h : hits) clusters.add(new AHDCCluster(new PreCluster(new ArrayList<>(List.of(h)))));
        return new TrackCandidate(clusters);
    }

    @Test
    public void tracksShareNoHitAndAreMarked() {
        List<Hit> a = hits(1, 5), b = hits(11, 4), c = hits(21, 2);
        ArrayList<Hit> all = new ArrayList<>(a);
        all.addAll(b);
        all.addAll(c);
        TrackCandidate large = candidate(a), other = candidate(b), twoClusters = candidate(c);
        TrackCandidate clash = candidate(List.of(a.get(4), b.get(0), b.get(1))); // shares a hit with the larger candidate
        TrackFinder finder = (h, atof) -> {
            for (Hit hit : h) assertTrue("hit " + hit.getId() + " still marked as used", hit.is_NoUsed());
            return TrackFinderResult.ok(new ArrayList<>(List.of(clash, twoClusters, other, large)));
        };
        ArrayList<TrackCandidate> found = GNNTrackFinder.fallbackTracks(finder, all, List.of());
        assertEquals(List.of(large, other), found);

        ArrayList<Track> tracks = new ArrayList<>();
        for (TrackCandidate t : List.of(large, other, clash)) {
            Track track = new Track(t);
            track.set_p_drift(160);
            tracks.add(track);
        }
        HipoDataEvent ev = emptyEvent();
        DataBank bank = new RecoBankWriter().fillAHDCTrackBank(ev, tracks);
        assertEquals(-1f, bank.getFloat("p_drift", 0), 0f);
        assertEquals(-1f, bank.getFloat("p_drift", 1), 0f);
        assertEquals("not a fallback track", 160f, bank.getFloat("p_drift", 2), 0f);
    }

    private static HipoDataEvent emptyEvent() {
        String old = System.getProperty("CLAS12DIR");
        if (old == null) System.setProperty("CLAS12DIR", new File("../../etc/bankdefs/hipo4").isDirectory() ? "../../" : ".");
        HipoDataEvent ev = TestEvent.get(DetectorType.ATOF);
        if (old == null) System.clearProperty("CLAS12DIR");
        ev.removeBanks(ev.getBankList());
        return ev;
    }
}
