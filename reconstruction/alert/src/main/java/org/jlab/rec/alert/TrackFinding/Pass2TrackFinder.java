package org.jlab.rec.alert.TrackFinding;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import org.jlab.rec.ahdc.AHDCCluster.AHDCCluster;
import org.jlab.rec.ahdc.Hit.Hit;
import org.jlab.rec.alert.AI.GNNPrediction;
import org.jlab.rec.alert.Track.AtofHitStub;
import org.jlab.rec.alert.Track.CandidateType;
import org.jlab.rec.alert.Track.TrackCandidate;
import org.jlab.rec.alert.TrackFinding.pass2.EventContext;
import org.jlab.rec.alert.TrackFinding.pass2.GeometryWireModel;
import org.jlab.rec.alert.TrackFinding.pass2.Pass2Candidate;
import org.jlab.rec.alert.TrackFinding.pass2.Pass2Engine;
import org.jlab.rec.alert.TrackFinding.pass2.WireModel;

/**
 * GNN, then the second-pass engine on the hits no GNN track uses (every event), then the classical fallback only if
 * the event still has no track (ALERT secondPass key, finder mode AI_GNN). Engine candidates become
 * {@link TrackCandidate}s with per-superlayer clusters built as for GNN tracks, typed AHDC_ATOF (S seed) or AHDC_ONLY (A seed).
 */
public class Pass2TrackFinder implements TrackFinder {

    private final GNNTrackFinder gnn;
    private final Pass2Engine engine = new Pass2Engine();

    public Pass2TrackFinder() {
        this(new GNNTrackFinder());
    }

    /** For tests, which have no network. */
    protected Pass2TrackFinder(GNNTrackFinder gnn) {
        this.gnn = gnn;
    }

    @Override
    public TrackFinderResult findTracks(ArrayList<Hit> ahdcHits, List<AtofHitStub> atofHits) {
        return findTracks(ahdcHits, atofHits, EventContext.EMPTY);
    }

    public TrackFinderResult findTracks(ArrayList<Hit> ahdcHits, List<AtofHitStub> atofHits, EventContext ctx) {
        if (ahdcHits == null || ahdcHits.size() > GNNTrackFinder.MAX_HITS_FOR_GNN) {
            return gnn.findTracks(ahdcHits, atofHits);
        }
        ArrayList<TrackCandidate> tracks = gnn.gnnOnly(ahdcHits, atofHits);
        addTracks(tracks, ahdcHits, ctx);
        return TrackFinderResult.ok(gnn.withFallback(tracks, ahdcHits, atofHits));
    }

    /** Adds to the GNN candidates {@code tracks} the tracks that the engine finds on the hits no GNN track uses. */
    protected void addTracks(ArrayList<TrackCandidate> tracks, ArrayList<Hit> ahdcHits, EventContext ctx) {
        // hits of GNN tracks that survive the >= 3-cluster cut are reserved
        Set<Hit> reserved = Collections.newSetFromMap(new IdentityHashMap<>());
        for (TrackCandidate c : tracks) if (c.get_Clusters().size() >= 3) reserved.addAll(c.getHits());
        int n = ahdcHits.size();
        WireModel wm = new GeometryWireModel(ahdcHits);
        double[] doca = new double[n];
        boolean[] avail = new boolean[n];
        for (int i = 0; i < n; i++) {
            Hit h = ahdcHits.get(i);
            doca[i] = h.getDoca();
            avail[i] = !reserved.contains(h) && wm.layer(i) >= 0 && Double.isFinite(doca[i]);
        }

        for (Pass2Candidate pc : engine.runChain(wm, doca, avail, ctx).accepted()) {
            ArrayList<Hit> hits = new ArrayList<>(pc.hits.length);
            for (int i : pc.hits) hits.add(ahdcHits.get(i));
            ArrayList<AHDCCluster> clusters = GNNPrediction.buildSuperlayerClusters(hits);
            if (clusters.size() < 3) continue;
            TrackCandidate c = new TrackCandidate(clusters);
            c.setType(pc.seed == 'S' ? CandidateType.AHDC_ATOF : CandidateType.AHDC_ONLY);
            c.setPass2(pc.seed == 'S' ? 1 : 2, pc.chi2nFit);
            tracks.add(c);
        }
    }
}
