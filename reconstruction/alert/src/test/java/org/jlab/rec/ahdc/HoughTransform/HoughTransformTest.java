package org.jlab.rec.ahdc.HoughTransform;

import org.jlab.rec.alert.AlertTier1;
import org.jlab.rec.ahdc.AHDCCluster.AHDCCluster;
import org.jlab.rec.ahdc.Hit.Hit;
import org.jlab.rec.ahdc.PreCluster.PreCluster;
import org.jlab.rec.alert.Track.TrackCandidate;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class HoughTransformTest {

    private static final double[] RADII = {35, 45, 49, 55, 59, 65, 68};   // mm

    @Before
    public void on() {
        AlertTier1.set(true);
    }

    @After
    public void off() {
        AlertTier1.set(false);
    }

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

    /** Clusters on a few circles through the beam line, plus noise; some repeat a (u,v) cell. */
    private static List<AHDCCluster> randomEvent(Random random, int size) {
        List<AHDCCluster> clusters = new ArrayList<>();
        int tracks = random.nextInt(4);
        for (int t = 0; t < tracks; t++) {
            double phi0 = 2 * Math.PI * random.nextDouble();
            double diameter = 100 + 900 * random.nextDouble();
            for (double r : RADII) {
                if (clusters.size() < size) clusters.add(cluster(r, phi0 + Math.asin(r / diameter)));
            }
        }
        while (clusters.size() < size) {
            double radius = RADII[random.nextInt(RADII.length)];
            double phi = 2 * Math.PI * random.nextDouble();
            clusters.add(cluster(radius, phi));
            // same cell, different cluster
            if (random.nextInt(8) == 0) clusters.add(cluster(radius, phi + 1e-7));
        }
        return clusters;
    }

    /** Runs both implementations on the same clusters and returns the number of candidates. */
    private static int compare(List<AHDCCluster> clusters) {
        List<AHDCCluster> expectedLeft = new ArrayList<>(clusters);
        List<AHDCCluster> actualLeft = new ArrayList<>(clusters);
        List<TrackCandidate> expected = ReferenceHoughTransform.find_tracks(expectedLeft);
        HoughTransform hough = new HoughTransform();
        hough.find_tracks(actualLeft);
        List<TrackCandidate> actual = hough.get_AHDCTrackCandidates();

        assertEquals(expected.size(), actual.size());
        for (int i = 0; i < expected.size(); i++) {
            assertSameClusters(expected.get(i).get_Clusters(), actual.get(i).get_Clusters());
        }
        assertSameClusters(expectedLeft, actualLeft);
        return actual.size();
    }

    private static void assertSameClusters(List<AHDCCluster> expected, List<AHDCCluster> actual) {
        assertEquals(expected.size(), actual.size());
        for (int i = 0; i < expected.size(); i++) assertSame(expected.get(i), actual.get(i));
    }

    @Test
    public void sameCandidatesAsReferenceOnRandomEvents() {
        Random random = new Random(1);
        int candidates = 0;
        for (int event = 0; event < 200; event++) {
            candidates += compare(randomEvent(random, 1 + random.nextInt(event % 100 == 0 ? 40 : 12)));
        }
        assertTrue(candidates > 100);
    }

    /**
     * Clusters at small radius in a narrow phi range put maxima in the first or last theta bin, where the
     * switch-off path throws ArrayIndexOutOfBoundsException.
     */
    private static List<AHDCCluster> edgeEvent(Random random) {
        List<AHDCCluster> clusters = new ArrayList<>();
        double radius = 17 + 3 * random.nextDouble();
        double phi = Math.PI / 2 * random.nextInt(4) + 0.1 * (random.nextDouble() - 0.5);
        int size = 6 + random.nextInt(12);
        for (int i = 0; i < size; i++) {
            clusters.add(cluster(radius + 0.2 * random.nextInt(20), phi + 0.02 * random.nextGaussian()));
        }
        return clusters;
    }

    /** True when the reference throws at an edge maximum; the new implementation must then throw too. */
    private static boolean referenceThrows(List<AHDCCluster> clusters) {
        try {
            ReferenceHoughTransform.find_tracks(new ArrayList<>(clusters));
        } catch (ArrayIndexOutOfBoundsException e) {
            assertThrows(ArrayIndexOutOfBoundsException.class,
                    () -> new HoughTransform().find_tracks(new ArrayList<>(clusters)));
            return true;
        }
        compare(clusters);
        return false;
    }

    @Test
    public void sameCandidatesAsReferenceAtEdgeBins() {
        Random random = new Random(2);
        int edge = 0;
        for (int event = 0; event < 30; event++) {
            List<AHDCCluster> clusters = edgeEvent(random);
            compare(clusters);
            AlertTier1.set(false);
            if (referenceThrows(clusters)) edge++;
            AlertTier1.set(true);
        }
        assertTrue(edge > 0);
    }

    @Test
    public void sameCandidatesAsReferenceWithSwitchOff() {
        AlertTier1.set(false);
        Random random = new Random(3);
        int completed = 0;
        for (int event = 0; event < 20; event++) {
            if (!referenceThrows(randomEvent(random, 1 + random.nextInt(14)))) completed++;
        }
        assertTrue(completed > 0);
    }
}
