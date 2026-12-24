package org.jlab.rec.ahdc.HoughTransform;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.jlab.rec.ahdc.AHDCCluster.AHDCCluster;
import org.jlab.rec.ahdc.Hit.Hit;
import org.jlab.rec.ahdc.PreCluster.PreCluster;
import org.junit.Test;

public class HoughTransformTest {

    private static AHDCCluster cluster(double radius, double phi) {
        ArrayList<Hit> hits = new ArrayList<>();
        hits.add(new Hit(1, 1, 1, 1, 0, 0, 0));
        AHDCCluster c = new AHDCCluster(new PreCluster(hits));
        double x = -radius * Math.sin(phi);
        double y = -radius * Math.cos(phi);
        c.set_Radius(radius);
        c.set_Phi(phi);
        c.set_X(x);
        c.set_Y(y);
        c.set_U(x / (x * x + y * y));
        c.set_V(y / (x * x + y * y));
        return c;
    }

    /** Clusters at small radius in a narrow phi range put accumulator maxima in the first or last theta bin. */
    @Test
    public void maximumInAnEdgeBinDoesNotThrow() {
        Random random = new Random(2);
        for (int event = 0; event < 30; event++) {
            List<AHDCCluster> clusters = new ArrayList<>();
            double radius = 17 + 3 * random.nextDouble();
            double phi = Math.PI / 2 * random.nextInt(4) + 0.1 * (random.nextDouble() - 0.5);
            int size = 6 + random.nextInt(12);
            for (int i = 0; i < size; i++) {
                clusters.add(cluster(radius + 0.2 * random.nextInt(20), phi + 0.02 * random.nextGaussian()));
            }
            new HoughTransform().find_tracks(clusters);
        }
    }
}
