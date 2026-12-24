package org.jlab.rec.ahdc.PreCluster;

import org.jlab.rec.alert.AlertTier1;
import org.jlab.rec.ahdc.Hit.Hit;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.*;

public class PreClusterMergingTest {

    // Tier-1 switch on for this class.
    @BeforeClass
    public static void tier1On() {
        AlertTier1.set(true);
    }

    @AfterClass
    public static void restoreTier1() {
        AlertTier1.set(false);
    }

    private static class TestHit extends Hit {
        private final int nbWires;
        private final double radius;
        private final double phi;
        private final double x;
        private final double y;

        TestHit(int id, int superLayer, int layer, int wire, int nbWires,
                double radius, double phi, double adc, double time) {
            super(id, superLayer, layer, wire, 0.5, adc, time);
            setADC(adc);
            this.nbWires = nbWires;
            this.radius = radius;
            this.phi = phi;
            this.x = -radius * Math.sin(phi);
            this.y = -radius * Math.cos(phi);
        }

        @Override
        public int getNbOfWires() {
            return nbWires;
        }

        @Override
        public double getRadius() {
            return radius;
        }

        @Override
        public double getPhi() {
            return phi;
        }

        @Override
        public double getX() {
            return x;
        }

        @Override
        public double getY() {
            return y;
        }
    }

    @Test
    public void testPreClusterSizePreservesNumWire() {
        ArrayList<Hit> hits = new ArrayList<>();
        hits.add(new TestHit(1, 2, 1, 10, 56, 42.0, 0.50, 400.0, 100.0));
        hits.add(new TestHit(2, 2, 1, 11, 56, 42.0, 0.61, 420.0, 105.0));
        hits.add(new TestHit(3, 2, 1, 12, 56, 42.0, 0.72, 410.0, 110.0));

        PreCluster pc = new PreCluster(hits);
        assertEquals(3, pc.getClusterSize());
        assertEquals(56.0, pc.get_Num_wire(), 1e-9);
    }

    @Test
    public void testMultiHitWireAndOffTimeSameWirePreserved() {
        PreClusterFinder finder = new PreClusterFinder();
        // Same wire (wire 10): two on-time hits + one off-time hit, plus one compatible neighbor on wire 11
        Hit w10Early = new TestHit(1, 2, 1, 10, 56, 42.0, 0.50, 500.0, 100.0);
        Hit w10Second = new TestHit(2, 2, 1, 10, 56, 42.0, 0.50, 520.0, 120.0);
        Hit w10OffTime = new TestHit(3, 2, 1, 10, 56, 42.0, 0.50, 510.0, 400.0);
        Hit w11Compat = new TestHit(4, 2, 1, 11, 56, 42.0, 0.61, 490.0, 115.0);

        List<Hit> hits = new ArrayList<>(Arrays.asList(w10Early, w10Second, w10OffTime, w11Compat));
        finder.findPreclusters(hits);
        ArrayList<PreCluster> pcs = finder.get_AHDCPreClusters();

        assertEquals(2, pcs.size());
        Set<Integer> observedIds = new HashSet<>();
        int totalHits = 0;
        for (PreCluster pc : pcs) {
            assertEquals(pc.get_hits_list().size(), pc.getClusterSize());
            totalHits += pc.getClusterSize();
            for (Hit h : pc.get_hits_list()) {
                observedIds.add(h.getId());
            }
        }
        assertEquals(4, totalHits);
        assertEquals(new HashSet<>(Arrays.asList(1, 2, 3, 4)), observedIds);

        // Identify the 3-hit on-time cluster and 1-hit off-time cluster
        PreCluster large = pcs.get(0).getClusterSize() == 3 ? pcs.get(0) : pcs.get(1);
        PreCluster small = pcs.get(0).getClusterSize() == 1 ? pcs.get(0) : pcs.get(1);
        assertEquals(3, large.getClusterSize());
        assertEquals(1, small.getClusterSize());
        assertEquals(3, small.get_hits_list().get(0).getId());
    }

    @Test
    public void testOffTimeAdjacentNeighborRemainsUnmerged() {
        PreClusterFinder finder = new PreClusterFinder();
        Hit h1 = new TestHit(1, 1, 1, 5, 47, 32.0, 0.40, 500.0, 50.0);
        Hit h2 = new TestHit(2, 1, 1, 6, 47, 32.0, 0.53, 500.0, 300.0); // |dt| = 250 > 180

        finder.findPreclusters(new ArrayList<>(Arrays.asList(h1, h2)));
        ArrayList<PreCluster> pcs = finder.get_AHDCPreClusters();

        assertEquals(2, pcs.size());
        assertEquals(1, pcs.get(0).getClusterSize());
        assertEquals(1, pcs.get(1).getClusterSize());
    }

    @Test
    public void testIncompatibleAdcRatioNeighborRemainsUnmerged() {
        PreClusterFinder finder = new PreClusterFinder();
        Hit h1 = new TestHit(1, 3, 1, 15, 72, 52.0, 1.00, 100.0, 80.0);
        Hit h2 = new TestHit(2, 3, 1, 16, 72, 52.0, 1.09, 1500.0, 85.0); // ratio = 15 > 10

        finder.findPreclusters(new ArrayList<>(Arrays.asList(h1, h2)));
        ArrayList<PreCluster> pcs = finder.get_AHDCPreClusters();

        assertEquals(2, pcs.size());
        assertEquals(1, pcs.get(0).getClusterSize());
        assertEquals(1, pcs.get(1).getClusterSize());
    }

    @Test
    public void testWrapAroundWireMergesWhenCompatible() {
        PreClusterFinder finder = new PreClusterFinder();
        int nbWires = 47;
        Hit wire1 = new TestHit(1, 1, 1, 1, nbWires, 32.0, 0.02, 500.0, 90.0);
        Hit wireN = new TestHit(2, 1, 1, nbWires, nbWires, 32.0, 6.26, 650.0, 110.0);

        finder.findPreclusters(new ArrayList<>(Arrays.asList(wire1, wireN)));
        ArrayList<PreCluster> pcs = finder.get_AHDCPreClusters();

        assertEquals(1, pcs.size());
        assertEquals(2, pcs.get(0).getClusterSize());
        assertEquals(nbWires, (int) pcs.get(0).get_Num_wire());
    }
}
