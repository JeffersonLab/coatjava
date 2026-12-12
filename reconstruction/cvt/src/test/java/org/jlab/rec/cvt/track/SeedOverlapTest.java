package org.jlab.rec.cvt.track;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import org.jlab.detector.base.DetectorType;
import org.jlab.geom.prim.Point3D;
import org.jlab.rec.cvt.bmt.BMTType;
import org.jlab.rec.cvt.cluster.Cluster;
import org.jlab.rec.cvt.cross.Cross;
import org.jlab.rec.cvt.hit.Hit;
import org.jlab.rec.cvt.hit.Strip;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class SeedOverlapTest {
    @Test
    public void indexedPassRetainsSameSeedObjectsInSameOrder() {
        List<Seed> seeds = new ArrayList<>();
        Cross shared = cross(1, 1);
        for (int i = 0; i < 36; i++) {
            Cross second = cross(2, 10 + i);
            seeds.add(seed(4 + i % 2, 5 + i % 3, shared, second));
            seeds.add(seed(4 + (i + 1) % 2, 5 + i % 3, shared, second));
            seeds.add(seed(5, 6 + i % 5, shared, second, cross(3, 100 + i)));
        }
        Seed duplicate = seeds.get(0);
        seeds.add(seed(4, 5, shared, cross(2, 10)));
        Seed withoutKey = seed(5, 7, shared, cross(4, 200));
        withoutKey.setKey(null);
        seeds.add(withoutKey);
        Seed isolated = seed(5, 6.5, cross(5, 201));
        seeds.add(isolated);

        checkSameSelection(seeds);
        Collections.shuffle(seeds, new Random(8));
        checkSameSelection(seeds);

        seeds.add(duplicate);
        checkSameSelection(seeds);
    }

    @Test
    public void disjointSeedReturnsAfterMultiplePrunePasses() {
        Cross left = cross(1, 1);
        Cross right = cross(2, 2);
        Seed first = seed(4, 1, left, cross(4, 4));
        Seed bridge = seed(4, 2, left, right);
        Seed last = seed(4, 3, right, cross(3, 3));
        assertTrue(first.overlapWithUsingClusters(bridge));
        assertTrue(bridge.overlapWithUsingClusters(last));
        assertFalse(first.overlapWithUsingClusters(last));

        List<Seed> seeds = new ArrayList<>(List.of(first, bridge, last));
        Seed.removeOverlappingSeeds(seeds);
        assertEquals(List.of(last, first), seeds);
        assertEquals(-99999, bridge.getId());
    }

    private static void checkSameSelection(List<Seed> seeds) {
        List<Seed> original = Seed.getOverlapRemovedSeeds1Pass(seeds, false);
        List<Seed> indexed = Seed.getOverlapRemovedSeeds1Pass(seeds);
        assertEquals(original.size(), indexed.size());
        for (int i = 0; i < original.size(); i++) {
            assertSame(original.get(i), indexed.get(i));
        }
    }

    private static Seed seed(int ndf, double chi2, Cross... crosses) {
        Seed seed = new Seed(new ArrayList<>(List.of(crosses)));
        seed.setNDF(ndf);
        seed.setChi2(chi2);
        return seed;
    }

    private static Cross cross(int layer, int id) {
        Cross cross = new Cross(DetectorType.BMT, BMTType.C, 1, (layer + 1) / 2, id);
        Cluster cluster = new Cluster(DetectorType.BMT, BMTType.C, 1, layer, id);
        cluster.setSeed(new Hit(DetectorType.BMT, BMTType.C, 1, layer, new Strip(id, 1, 0)));
        cross.setCluster1(cluster);
        cross.setPoint(new Point3D(layer, 0, 0));
        cross.setPoint0(new Point3D(layer, 0, 0));
        return cross;
    }
}
