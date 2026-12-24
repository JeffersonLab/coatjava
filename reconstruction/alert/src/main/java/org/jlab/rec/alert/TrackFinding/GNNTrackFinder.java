package org.jlab.rec.alert.TrackFinding;

import org.jlab.rec.alert.AlertTier1;
import org.jlab.rec.alert.AI.GNNPrediction;
import org.jlab.rec.alert.AI.ModelTrackFindingGNN;
import org.jlab.rec.ahdc.Hit.Hit;
import org.jlab.rec.alert.Track.AtofHitStub;
import org.jlab.rec.alert.Track.TrackCandidate;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

/** GravNet-based track finder. Builds a per-event hit graph from the AHDC
 *  hits and (when present) the ATOF::hits bank, runs the exported edge
 *  scorer, extracts tracks via connected components on edges with score
 *  &ge; 0.1, and packages each surviving track as a {@link TrackCandidate}
 *  backed by per-superlayer {@link org.jlab.rec.ahdc.AHDCCluster.AHDCCluster}s.
 */
public class GNNTrackFinder implements TrackFinder {

    private static final Logger LOGGER = Logger.getLogger(GNNTrackFinder.class.getName());

    /** Above this hit count the graph builder + GNN inference is too slow to
     *  be useful, so the event is skipped (no GNN tracks produced). */
    static final int MAX_HITS_FOR_GNN = 500;

    /** Classical Hough finder, run only when the GNN returned no candidate with at least 3 clusters (Tier-1 key on),
     *  so its tracks cannot share a hit with a GNN track; a greedy filter keeps the fallback tracks hit-disjoint
     *  among themselves. */
    private final TrackFinder fallback = newFallback();

    private static TrackFinder newFallback() {
        return AlertTier1.on() ? new HoughTrackFinder() : null;
    }

    private static boolean hasTrack(List<TrackCandidate> t) {
        for (TrackCandidate c : t) if (c.get_Clusters().size() >= 3) return true;
        return false;
    }

    static ArrayList<TrackCandidate> fallbackTracks(TrackFinder fallback, ArrayList<Hit> hits, List<AtofHitStub> atofHits) {
        for (Hit h : hits) h.setUse(false);   // the GNN path may have marked hits as used
        TrackFinderResult r = fallback.findTracks(hits, atofHits);
        ArrayList<TrackCandidate> cand = new ArrayList<>();
        if (r == null || !r.isValid()) return cand;
        for (TrackCandidate c : r.getTracks()) if (c.get_Clusters().size() >= 3) cand.add(c);
        // larger candidates first, then drop any that shares a hit with an accepted one
        cand.sort((a, b) -> Integer.compare(b.getHits().size(), a.getHits().size()));
        java.util.Set<Hit> used = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        ArrayList<TrackCandidate> out = new ArrayList<>();
        for (TrackCandidate c : cand) {
            boolean clash = false;
            for (Hit h : c.getHits()) if (used.contains(h)) { clash = true; break; }
            if (clash) continue;
            used.addAll(c.getHits());
            c.setFallback(true);
            out.add(c);
        }
        return out;
    }

    private final ModelTrackFindingGNN model;
    private final GNNPrediction        predictor;

    public GNNTrackFinder() {
        this.model     = new ModelTrackFindingGNN();
        this.predictor = new GNNPrediction();
    }

    /** GNN candidates without the classical fallback (the caller checks the hit cap). */
    ArrayList<TrackCandidate> gnnOnly(ArrayList<Hit> ahdcHits, List<AtofHitStub> atofHits) {
        return predictor.prediction(ahdcHits, atofHits, model);
    }

    /** {@code tracks}, or the classical fallback's candidates when the fallback is on and none of them is a track. */
    ArrayList<TrackCandidate> withFallback(ArrayList<TrackCandidate> tracks, ArrayList<Hit> ahdcHits, List<AtofHitStub> atofHits) {
        if (fallback != null && !hasTrack(tracks)) return fallbackTracks(fallback, ahdcHits, atofHits);
        return tracks;
    }

    /** With an empty {@code atofHits} list the GNN still runs on AHDC-only graphs. */
    @Override
    public TrackFinderResult findTracks(ArrayList<Hit> ahdcHits, List<AtofHitStub> atofHits) {
        if (ahdcHits == null || ahdcHits.size() > MAX_HITS_FOR_GNN) {
            if (ahdcHits != null) {
                LOGGER.info("Too many AHDC_Hits in AHDC::hits, skipping GNN track finding for this event");
            }
            return TrackFinderResult.ok(new ArrayList<>());
        }

        return TrackFinderResult.ok(withFallback(gnnOnly(ahdcHits, atofHits), ahdcHits, atofHits));
    }
}
