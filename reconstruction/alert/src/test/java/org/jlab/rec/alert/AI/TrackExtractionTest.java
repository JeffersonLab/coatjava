package org.jlab.rec.alert.AI;

import static org.junit.Assert.*;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.jlab.rec.alert.AlertTier1;
import org.jlab.geom.prim.Line3D;
import org.jlab.rec.ahdc.AHDCCluster.AHDCCluster;
import org.jlab.rec.ahdc.Hit.Hit;
import org.jlab.rec.ahdc.PreCluster.PreCluster;
import org.jlab.rec.alert.TrackFinding.GNNTrackFinder;
import org.jlab.rec.alert.TrackFinding.HoughTrackFinder;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

public class TrackExtractionTest {

    // The finder behaviour under test is the tier-1 one.
    @BeforeClass
    public static void tier1On() {
        AlertTier1.set(true);
    }

    @AfterClass
    public static void restoreTier1() {
        AlertTier1.set(false);
    }

    private static final class TestHit extends Hit {
        private final Line3D line;
        private final double x;
        private final double y;
        private final double phi;
        private final double radius;
        private final int nbOfWires;

        TestHit(int id, int sl, int layer, int wire, int nbOfWires,
                double radius, double theta, double adc, double time) {
            super(id, sl, layer, wire, 0.5, adc, time);
            this.nbOfWires = nbOfWires;
            this.radius = radius;
            this.phi = theta;
            this.x = radius * Math.cos(theta);
            this.y = radius * Math.sin(theta);
            double twist = (layer == 1) ? 0.02 : -0.02;
            this.line = new Line3D(
                    this.x, this.y, -150.0,
                    radius * Math.cos(theta + twist), radius * Math.sin(theta + twist), 150.0);
            setADC(adc);
        }

        @Override
        public Line3D getLine() {
            return line;
        }

        @Override
        public int getNbOfWires() {
            return nbOfWires;
        }

        @Override
        public double getX() {
            return x;
        }

        @Override
        public double getY() {
            return y;
        }

        @Override
        public double getPhi() {
            return phi;
        }

        @Override
        public double getRadius() {
            return radius;
        }
    }

    private static Hit ahdcHit(int id, int sl, int layer, int wire, double time) {
        return new TestHit(id, sl, layer, wire, 47, 30.0 + sl * 10.0, 0.2 * sl, 200.0, time);
    }

    @Test
    public void constantsAndFallbackConfigured() throws Exception {
        assertEquals(3, GNNConstants.maxLayerGap());
        assertEquals(2.0, GNNConstants.GAP_NORM, 1e-12);
        assertEquals(260.0, GNNConstants.TIME_GATE, 1e-12);
        assertEquals(280.0, GNNConstants.TIME_SPAN, 1e-12);

        Method newFallback = GNNTrackFinder.class.getDeclaredMethod("newFallback");
        newFallback.setAccessible(true);
        Object fallback = newFallback.invoke(null);
        assertNotNull(fallback);
        assertTrue(fallback instanceof HoughTrackFinder);
    }

    @Test
    public void extractorSplitsByTimeGateAndMergesWhenDisabled() {
        Hit[] nodeToSource = new Hit[] {
            ahdcHit(1, 1, 1, 10, 20.0),
            ahdcHit(2, 2, 1, 10, 25.0),
            ahdcHit(3, 3, 1, 10, 30.0),
            ahdcHit(4, 1, 1, 11, 250.0),
            ahdcHit(5, 2, 1, 11, 255.0),
            ahdcHit(6, 3, 1, 11, 260.0)
        };
        long[][] edgeIndex = new long[][] {
            {0, 1, 3, 4, 2},
            {1, 2, 4, 5, 3}
        };
        float[] scores = new float[] {0.9f, 0.9f, 0.9f, 0.9f, 0.5f};

        List<int[]> split = SeedExtendTrackExtractor.extract(scores, edgeIndex, nodeToSource, 6, 150.0, 150.0);
        assertEquals(2, split.size());
        assertArrayEquals(new int[] {0, 1, 2}, split.get(0));
        assertArrayEquals(new int[] {3, 4, 5}, split.get(1));

        List<int[]> merged = SeedExtendTrackExtractor.extract(scores, edgeIndex, nodeToSource, 6, 0.0, 0.0);
        assertEquals(1, merged.size());
        assertArrayEquals(new int[] {0, 1, 2, 3, 4, 5}, merged.get(0));
    }

    @Test
    public void extractorKeyOffIsStockConnectedComponents() {
        try {
            AlertTier1.set(false);
            Hit[] nodeToSource = new Hit[] {
                ahdcHit(1, 1, 1, 10, 20.0),
                ahdcHit(2, 2, 1, 10, 25.0),
                ahdcHit(3, 3, 1, 10, 30.0),
                ahdcHit(4, 1, 1, 11, 250.0),
                ahdcHit(5, 2, 1, 11, 255.0),
                ahdcHit(6, 3, 1, 11, 260.0)
            };
            long[][] edgeIndex = new long[][] {
                {0, 1, 3, 4, 2},
                {1, 2, 4, 5, 3}
            };
            float[] scores = new float[] {0.9f, 0.9f, 0.9f, 0.9f, 0.5f};
            List<int[]> tracks = SeedExtendTrackExtractor.extract(scores, edgeIndex, nodeToSource, 6);
            assertEquals(1, tracks.size());
            assertArrayEquals(new int[] {0, 1, 2, 3, 4, 5}, tracks.get(0));
        } finally {
            AlertTier1.set(true);
        }
    }

    @Test
    public void extractorRejectsTransitiveAtofBridgingAndAttachesBestTrack() {
        // Nodes 0..2: AHDC track A; Nodes 3..5: AHDC track B; Node 6: ATOF (nodeToSource[6] == null)
        Hit[] nodeToSource = new Hit[] {
            ahdcHit(1, 1, 1, 10, 20.0),
            ahdcHit(2, 2, 1, 10, 22.0),
            ahdcHit(3, 3, 1, 10, 24.0),
            ahdcHit(4, 1, 1, 25, 21.0),
            ahdcHit(5, 2, 1, 25, 23.0),
            ahdcHit(6, 3, 1, 25, 25.0),
            null
        };
        long[][] edgeIndex = new long[][] {
            {0, 1, 3, 4, 2, 5},
            {1, 2, 4, 5, 6, 6}
        };
        float[] scores = new float[] {0.9f, 0.9f, 0.9f, 0.9f, 0.85f, 0.40f};

        List<int[]> tracks = SeedExtendTrackExtractor.extract(scores, edgeIndex, nodeToSource, 7, 150.0, 150.0);
        assertEquals(2, tracks.size());
        // Sorted by descending size: A (with attached ATOF node 6) has size 4, B has size 3.
        assertArrayEquals(new int[] {0, 1, 2, 6}, tracks.get(0));
        assertArrayEquals(new int[] {3, 4, 5}, tracks.get(1));
    }

    @Test
    public void extractorCompLayerGuardSeparatesDisjointMultiNodeTracksAndAllowsAdjacentClusters() {
        // Track A (0,1,2) with SL2L1 wire 10; Track B (3,4,5) with SL2L1 wire 25 (non-adjacent).
        // Strong intra-track edges (0.9), weak cross-track bridge edge 2-4 (0.4).
        Hit[] conflictHits = new Hit[] {
            ahdcHit(1, 1, 1, 10, 20.0),
            ahdcHit(2, 2, 1, 10, 22.0),
            ahdcHit(3, 3, 1, 10, 24.0),
            ahdcHit(4, 1, 1, 25, 21.0),
            ahdcHit(5, 2, 1, 25, 23.0),
            ahdcHit(6, 3, 1, 25, 25.0)
        };
        long[][] conflictEdges = new long[][] {
            {0, 1, 3, 4, 2},
            {1, 2, 4, 5, 4}
        };
        float[] conflictScores = new float[] {0.9f, 0.9f, 0.9f, 0.9f, 0.4f};

        List<int[]> split = SeedExtendTrackExtractor.extract(conflictScores, conflictEdges, conflictHits, 6);
        assertEquals(2, split.size());
        assertArrayEquals(new int[] {0, 1, 2}, split.get(0));
        assertArrayEquals(new int[] {3, 4, 5}, split.get(1));

        // Adjacent wires in SL2L1 across components: (10,11) in A and (12) in B -> contiguous cluster, allowed to merge.
        Hit[] adjHits = new Hit[] {
            ahdcHit(1, 1, 1, 10, 20.0),
            ahdcHit(2, 2, 1, 10, 22.0),
            ahdcHit(3, 2, 1, 11, 23.0),
            ahdcHit(4, 2, 1, 12, 24.0),
            ahdcHit(5, 3, 1, 11, 25.0)
        };
        long[][] adjEdges = new long[][] {
            {0, 0, 1, 3},
            {1, 2, 4, 4}
        };
        float[] adjScores = new float[] {0.9f, 0.9f, 0.9f, 0.7f};
        List<int[]> merged = SeedExtendTrackExtractor.extract(adjScores, adjEdges, adjHits, 5);
        assertEquals(1, merged.size());
        assertArrayEquals(new int[] {0, 1, 2, 3, 4}, merged.get(0));
    }

    @Test
    public void buildSuperlayerClustersRetainsLargerClusterSizeOverLowerPhi() {
        // Two disjoint PreClusters in SL=1, layer=1 with identical nbOfWires=47:
        // - 1-hit PreCluster at lower phi (wire 3, theta=-1.0)
        // - 2-hit PreCluster at higher phi (adjacent wires 20 & 21, theta=1.0 & 1.05)
        List<Hit> hits = Arrays.asList(
            new TestHit(1, 1, 1, 3, 47, 32.0, -1.0, 300.0, 20.0),
            new TestHit(2, 1, 1, 20, 47, 32.0, 1.00, 100.0, 20.0),
            new TestHit(3, 1, 1, 21, 47, 32.0, 1.05, 100.0, 20.0)
        );
        ArrayList<AHDCCluster> clusters = GNNPrediction.buildSuperlayerClusters(hits);

        assertEquals(1, clusters.size());
        ArrayList<PreCluster> pcs = clusters.get(0).get_PreClusters_list();
        assertEquals(1, pcs.size());
        PreCluster kept = pcs.get(0);
        assertEquals(2, kept.getClusterSize());
        assertEquals(47.0, kept.get_Num_wire(), 1e-9);
        assertEquals(2, kept.get_hits_list().size());
    }

    @Test
    public void buildSuperlayerClustersTieBreaksEqualSizeByPhiRef() {
        // Unambiguous SL1L1 and SL2L1 set phiRef near theta=1.0.
        // SL3L1 has two 1-hit PreClusters:
        // - wire 5 at theta=-1.5 (far from phiRef, lower Hit.getPhi(), higher ADC)
        // - wire 22 at theta=1.02 (near phiRef, higher Hit.getPhi(), lower ADC)
        List<Hit> hits = Arrays.asList(
            new TestHit(1, 1, 1, 20, 47, 32.0, 1.00, 150.0, 20.0),
            new TestHit(2, 2, 1, 21, 47, 42.0, 1.00, 150.0, 20.0),
            new TestHit(3, 3, 1, 5,  47, 52.0, -1.50, 500.0, 20.0),
            new TestHit(4, 3, 1, 22, 47, 52.0, 1.02, 100.0, 20.0)
        );
        ArrayList<AHDCCluster> clusters = GNNPrediction.buildSuperlayerClusters(hits);

        assertEquals(3, clusters.size());
        PreCluster sl3Kept = clusters.get(2).get_PreClusters_list().get(0);
        assertEquals(1, sl3Kept.getClusterSize());
        assertEquals(22, sl3Kept.get_hits_list().get(0).getWireId());
    }
}
