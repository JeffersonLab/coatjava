package org.jlab.rec.alert.AI;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.jlab.rec.alert.AlertTier1;
import org.jlab.rec.ahdc.Hit.Hit;

/** Track extraction from per-edge scores via score-ordered union-find with
 *  optional AHDC time-gate consistency, same-layer conflict guard, and
 *  non-bridging ATOF node attachment.
 * 
 * Code from: <url> https://gitlab.com/MathieuOuillon/track-finding </url>
 */
final class SeedExtendTrackExtractor {

    private SeedExtendTrackExtractor() {}

    /**
     * Extracts tracks using hit provenance and the configured default time gate and span. With the
     * Tier-1 key off this is the stock single-threshold connected-components extraction.
     */
    static List<int[]> extract(float[] scores, long[][] edgeIndex, Hit[] nodeToSource, int nNodes) {
        if (!AlertTier1.on()) return extractStock(scores, edgeIndex, nNodes);
        return extract(scores, edgeIndex, nodeToSource, nNodes, GNNConstants.TIME_GATE, GNNConstants.TIME_SPAN);
    }

    /** Extracts tracks using hit provenance, pairwise time gate (ns), and total track time span (ns). */
    static List<int[]> extract(float[] scores, long[][] edgeIndex, Hit[] nodeToSource, int nNodes,
                               double tGate, double spanMax) {
        if (nNodes <= 0 || scores == null || edgeIndex == null || edgeIndex.length < 2
                || edgeIndex[0] == null || edgeIndex[1] == null
                || edgeIndex[0].length != scores.length || edgeIndex[1].length != scores.length) {
            return new ArrayList<>();
        }
        if (nodeToSource != null && nodeToSource.length < nNodes) {
            return new ArrayList<>();
        }

        long[] src = edgeIndex[0];
        long[] dst = edgeIndex[1];

        boolean timeGateActive = (nodeToSource != null && tGate > 0.0 && Double.isFinite(tGate) && tGate < 1e8);
        boolean timeSpanActive = (nodeToSource != null && spanMax > 0.0 && Double.isFinite(spanMax) && spanMax < 1e8);
        boolean allowAtofBridge = (nodeToSource == null); // with hit times, ATOF nodes may not bridge AHDC components
        boolean compGuard = (nodeToSource != null); // with hit times, components may not merge across non-adjacent hits of one layer

        int[] parent = new int[nNodes];
        int[] compSize = new int[nNodes];
        boolean[] hasTime = new boolean[nNodes];
        double[] minTime = new double[nNodes];
        double[] maxTime = new double[nNodes];
        boolean[] nodeHasTime = new boolean[nNodes];
        double[] nodeTime = new double[nNodes];
        @SuppressWarnings("unchecked")
        List<Integer>[] compMembers = compGuard ? new List[nNodes] : null;

        for (int i = 0; i < nNodes; i++) {
            parent[i] = i;
            compSize[i] = 1;
            if (nodeToSource != null && nodeToSource[i] != null) {
                double t = nodeToSource[i].getTime();
                if (Double.isFinite(t)) {
                    hasTime[i] = true;
                    minTime[i] = t;
                    maxTime[i] = t;
                    nodeHasTime[i] = true;
                    nodeTime[i] = t;
                }
            }
            if (compMembers != null) {
                compMembers[i] = new ArrayList<>(1);
                compMembers[i].add(i);
            }
        }

        // Step 1: Score-ordered AHDC clustering (or full clustering when allowAtofBridge is true).
        List<Integer> candEdges = new ArrayList<>();
        for (int e = 0; e < scores.length; e++) {
            if (!(scores[e] >= GNNConstants.TRACK_SCORE_THRESHOLD)) continue;
            int s = (int) src[e];
            int d = (int) dst[e];
            if (s < 0 || s >= nNodes || d < 0 || d >= nNodes || s == d) continue;
            if (!allowAtofBridge && (nodeToSource[s] == null || nodeToSource[d] == null)) continue;
            candEdges.add(e);
        }
        candEdges.sort((a, b) -> {
            int cmp = Float.compare(scores[b], scores[a]);
            return (cmp != 0) ? cmp : Integer.compare(a, b);
        });

        for (int e : candEdges) {
            int u = (int) src[e];
            int v = (int) dst[e];
            if (timeGateActive && nodeHasTime[u] && nodeHasTime[v]
                    && Math.abs(nodeTime[u] - nodeTime[v]) > tGate) {
                continue;
            }
            int ru = find(parent, u);
            int rv = find(parent, v);
            if (ru == rv) continue;

            if (timeSpanActive && hasTime[ru] && hasTime[rv]) {
                double newMin = Math.min(minTime[ru], minTime[rv]);
                double newMax = Math.max(maxTime[ru], maxTime[rv]);
                if (newMax - newMin > spanMax) continue;
            }

            if (compGuard && hasComponentLayerConflict(compMembers[ru], compMembers[rv], nodeToSource)) {
                continue;
            }

            if (compSize[ru] < compSize[rv] || (compSize[ru] == compSize[rv] && ru > rv)) {
                int tmp = ru;
                ru = rv;
                rv = tmp;
            }
            parent[rv] = ru;
            compSize[ru] += compSize[rv];
            if (hasTime[rv]) {
                if (hasTime[ru]) {
                    minTime[ru] = Math.min(minTime[ru], minTime[rv]);
                    maxTime[ru] = Math.max(maxTime[ru], maxTime[rv]);
                } else {
                    hasTime[ru] = true;
                    minTime[ru] = minTime[rv];
                    maxTime[ru] = maxTime[rv];
                }
            }
            if (compMembers != null) {
                compMembers[ru].addAll(compMembers[rv]);
                compMembers[rv] = null;
            }
        }

        // Step 2: Non-bridging ATOF node attachment to the single best-scoring AHDC component.
        if (nodeToSource != null && !allowAtofBridge) {
            int[] bestRoot = new int[nNodes];
            float[] bestScore = new float[nNodes];
            int[] bestSize = new int[nNodes];
            Arrays.fill(bestRoot, -1);
            Arrays.fill(bestScore, -1.0f);

            for (int e = 0; e < scores.length; e++) {
                if (!(scores[e] >= GNNConstants.TRACK_SCORE_THRESHOLD)) continue;
                int s = (int) src[e];
                int d = (int) dst[e];
                if (s < 0 || s >= nNodes || d < 0 || d >= nNodes) continue;
                boolean sAhdc = (nodeToSource[s] != null);
                boolean dAhdc = (nodeToSource[d] != null);
                if (sAhdc == dAhdc) continue;

                int a = sAhdc ? d : s;
                int h = sAhdc ? s : d;
                int r = find(parent, h);
                if (compSize[r] < 2) continue;

                float sc = scores[e];
                if (bestRoot[a] < 0 || sc > bestScore[a]
                        || (sc == bestScore[a] && (compSize[r] > bestSize[a]
                            || (compSize[r] == bestSize[a] && r < bestRoot[a])))) {
                    bestRoot[a] = r;
                    bestScore[a] = sc;
                    bestSize[a] = compSize[r];
                }
            }

            for (int a = 0; a < nNodes; a++) {
                if (nodeToSource[a] == null && bestRoot[a] >= 0) {
                    parent[a] = bestRoot[a];
                }
            }
        }

        // Step 3: Collect surviving components deterministically.
        Map<Integer, List<Integer>> groups = new HashMap<>();
        for (int i = 0; i < nNodes; i++) {
            int r = find(parent, i);
            groups.computeIfAbsent(r, k -> new ArrayList<>()).add(i);
        }

        List<int[]> out = new ArrayList<>();
        for (List<Integer> members : groups.values()) {
            if (members.size() < GNNConstants.MIN_TRACK_NODES) continue;
            if (nodeToSource != null && !allowAtofBridge) {
                boolean hasAhdc = false;
                for (int idx : members) {
                    if (nodeToSource[idx] != null) {
                        hasAhdc = true;
                        break;
                    }
                }
                if (!hasAhdc) continue;
            }
            int[] arr = new int[members.size()];
            for (int i = 0; i < arr.length; i++) arr[i] = members.get(i);
            out.add(arr);
        }
        out.sort((a, b) -> {
            int cmp = Integer.compare(b.length, a.length);
            return (cmp != 0) ? cmp : Integer.compare(a[0], b[0]);
        });
        return out;
    }

    /** Stock extraction: union-find connected components at {@link GNNConstants#TRACK_SCORE_THRESHOLD}. */
    private static List<int[]> extractStock(float[] scores, long[][] edgeIndex, int nNodes) {
        if (nNodes <= 0 || scores == null || edgeIndex == null || edgeIndex[0].length != scores.length) {
            return new ArrayList<>();
        }
        long[] src = edgeIndex[0];
        long[] dst = edgeIndex[1];

        int[] parent = new int[nNodes];
        for (int i = 0; i < nNodes; i++) parent[i] = i;
        for (int e = 0; e < scores.length; e++) {
            if (scores[e] >= GNNConstants.TRACK_SCORE_THRESHOLD) {
                union(parent, (int) src[e], (int) dst[e]);
            }
        }

        Map<Integer, List<Integer>> groups = new HashMap<>();
        for (int i = 0; i < nNodes; i++) {
            int r = find(parent, i);
            groups.computeIfAbsent(r, k -> new ArrayList<>()).add(i);
        }

        List<int[]> out = new ArrayList<>();
        for (List<Integer> members : groups.values()) {
            if (members.size() < GNNConstants.MIN_TRACK_NODES) continue;
            int[] arr = new int[members.size()];
            for (int i = 0; i < arr.length; i++) arr[i] = members.get(i);
            out.add(arr);
        }
        return out;
    }

    private static boolean hasComponentLayerConflict(List<Integer> compA, List<Integer> compB, Hit[] nodeToSource) {
        if (compA == null || compB == null) return false;
        // Track per-(sl, layer) whether both components occupy it and whether any pair is adjacent (dw <= 1).
        for (int i = 0; i < compA.size(); i++) {
            Hit ha = nodeToSource[compA.get(i)];
            if (ha == null) continue;
            int sl = ha.getSuperLayerId();
            int lay = ha.getLayerId();
            // Skip duplicate checks for a (sl, lay) already tested in an earlier iteration of compA.
            boolean seenEarlier = false;
            for (int p = 0; p < i; p++) {
                Hit hp = nodeToSource[compA.get(p)];
                if (hp != null && hp.getSuperLayerId() == sl && hp.getLayerId() == lay) {
                    seenEarlier = true;
                    break;
                }
            }
            if (seenEarlier) continue;

            boolean sharedLayer = false;
            boolean anyAdjacent = false;
            for (int aIdx : compA) {
                Hit ha2 = nodeToSource[aIdx];
                if (ha2 == null || ha2.getSuperLayerId() != sl || ha2.getLayerId() != lay) continue;
                for (int bIdx : compB) {
                    Hit hb = nodeToSource[bIdx];
                    if (hb == null || hb.getSuperLayerId() != sl || hb.getLayerId() != lay) continue;
                    sharedLayer = true;
                    int nb = ha2.getNbOfWires() > 0 ? ha2.getNbOfWires() : hb.getNbOfWires();
                    int dw = Math.abs(ha2.getWireId() - hb.getWireId());
                    if (nb > 1) {
                        dw = Math.min(dw, nb - dw);
                    }
                    if (dw <= 1) {
                        anyAdjacent = true;
                        break;
                    }
                }
                if (anyAdjacent) break;
            }
            if (sharedLayer && !anyAdjacent) {
                return true;
            }
        }
        return false;
    }

    private static int find(int[] parent, int x) {
        while (parent[x] != x) {
            parent[x] = parent[parent[x]];
            x = parent[x];
        }
        return x;
    }

    private static void union(int[] parent, int a, int b) {
        int ra = find(parent, a);
        int rb = find(parent, b);
        if (ra != rb) parent[ra] = rb;
    }
}
