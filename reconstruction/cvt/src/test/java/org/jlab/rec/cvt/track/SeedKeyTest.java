package org.jlab.rec.cvt.track;

import java.util.ArrayList;
import java.util.List;
import org.jlab.detector.base.DetectorType;
import org.jlab.geom.prim.Point3D;
import org.jlab.rec.cvt.bmt.BMTType;
import org.jlab.rec.cvt.cluster.Cluster;
import org.jlab.rec.cvt.cross.Cross;
import org.jlab.rec.cvt.hit.Hit;
import org.jlab.rec.cvt.hit.Strip;
import org.junit.Test;
import static org.junit.Assert.assertArrayEquals;

public class SeedKeyTest {

    /**
     * SVT regions 1-3 use slots 0-2 and BMT layers 1-6 use slots 3-8,
     * so a BMT layer-1 cross does not overwrite the SVT region-1 cross.
     */
    @Test
    public void svtAndBmtCrossesHaveDistinctSlots() {
        Cross bst = new Cross(DetectorType.BST, BMTType.UNDEFINED, 1, 1, 17);
        bst.setCluster1(cluster(DetectorType.BST, BMTType.UNDEFINED, 1, 17));
        bst.setCluster2(cluster(DetectorType.BST, BMTType.UNDEFINED, 2, 18));
        bst.setPoint(new Point3D(1, 0, 0));
        bst.setPoint0(new Point3D(1, 0, 0));

        Seed seed = new Seed(new ArrayList<>(List.of(bst, bmt(1, 21), bmt(6, 26))));
        assertArrayEquals(new int[] {17, 0, 0, 21, 0, 0, 0, 0, 26}, seed.getKey().crossIds);
    }

    private static Cross bmt(int layer, int id) {
        Cross cross = new Cross(DetectorType.BMT, BMTType.C, 1, (layer + 1) / 2, id);
        cross.setCluster1(cluster(DetectorType.BMT, BMTType.C, layer, id));
        cross.setPoint(new Point3D(layer, 0, 0));
        cross.setPoint0(new Point3D(layer, 0, 0));
        return cross;
    }

    private static Cluster cluster(DetectorType detector, BMTType type, int layer, int id) {
        Cluster cluster = new Cluster(detector, type, 1, layer, id);
        cluster.setSeed(new Hit(detector, type, 1, layer, new Strip(id, 1, 0)));
        return cluster;
    }
}
