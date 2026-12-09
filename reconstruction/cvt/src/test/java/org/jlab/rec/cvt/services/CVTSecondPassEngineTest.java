package org.jlab.rec.cvt.services;

import java.util.List;
import org.jlab.detector.base.DetectorType;
import org.jlab.rec.cvt.bmt.BMTType;
import org.jlab.rec.cvt.cluster.Cluster;
import org.jlab.rec.cvt.hit.Hit;
import org.jlab.rec.cvt.hit.Strip;
import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class CVTSecondPassEngineTest {
    @Test
    public void relinksBothDetectorsToFinalClusterOwners() {
        for (DetectorType detector : List.of(DetectorType.BST, DetectorType.BMT)) {
            BMTType type = detector == DetectorType.BST ? BMTType.UNDEFINED : BMTType.C;
            Cluster surviving = new Cluster(detector, type, 1, 1, 2);
            surviving.setAssociatedTrackID(9);
            Cluster dropped = new Cluster(detector, type, 1, 1, 3);
            dropped.setAssociatedTrackID(-1);

            Hit survivingHit = hit(detector, type, 2, 1);
            Hit droppedHit = hit(detector, type, 3, 9);
            Hit noCluster = hit(detector, type, -1, 4);
            Hit missingCluster = hit(detector, type, 5, 9);
            CVTSecondPassEngine.relinkHits(List.of(survivingHit, droppedHit, noCluster, missingCluster),
                    List.of(surviving, dropped));

            assertEquals(9, survivingHit.getAssociatedTrackID());
            assertEquals(-1, droppedHit.getAssociatedTrackID());
            assertEquals(-1, noCluster.getAssociatedTrackID());
            assertEquals(-1, missingCluster.getAssociatedTrackID());
        }
    }

    @Test
    public void clearsInheritedTrackIdWhenSecondPassHasNoClusters() {
        Hit hit = hit(DetectorType.BMT, BMTType.C, 2, 9);
        CVTSecondPassEngine.relinkHits(List.of(hit), null);
        assertEquals(-1, hit.getAssociatedTrackID());
    }

    private static Hit hit(DetectorType detector, BMTType type, int clusterId, int trackId) {
        Hit hit = new Hit(detector, type, 1, 1, new Strip(1, 1, 0));
        hit.setAssociatedClusterID(clusterId);
        hit.setAssociatedTrackID(trackId);
        return hit;
    }
}
