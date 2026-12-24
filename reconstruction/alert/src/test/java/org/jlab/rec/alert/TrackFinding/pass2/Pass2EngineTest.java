package org.jlab.rec.alert.TrackFinding.pass2;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.Test;

/** Second-pass engine on synthetic, noise-free helices (linear stereo wire model, beam at the origin). */
public class Pass2EngineTest {

    /** stereo slope (rad/mm) and azimuth offset (rad) per layer, 11, 21, 22, 31, 32, 41, 42, 51. */
    private static final double[] SLOPE = {-0.00096, 0.00094, 0.00096, -0.00099, -0.001, 0.00105, 0.00106, -0.00101};
    private static final double[] OFFS = {0.16908, -0.1654, -0.16529, 0.17478, 0.17513, -0.17886, -0.17903, 0.17808};

    /** wires at the layer radius with azimuth linear in z. */
    private static final class LinearWires implements WireModel {
        private final int[] layer;
        private final double[] base;

        LinearWires(int[] layer, double[] wphi) {
            this.layer = layer.clone();
            this.base = new double[layer.length];
            for (int h = 0; h < layer.length; h++) base[h] = wphi[h] + OFFS[layer[h]];
        }

        @Override public int layer(int h) { return layer[h]; }
        @Override public double radius(int h) { return Pass2Config.RAD_L[layer[h]]; }
        @Override public double base(int h) { return base[h]; }
        @Override public double slope(int h) { return SLOPE[layer[h]]; }
        @Override public void at(int h, double z, double[] out) { out[0] = radius(h); out[1] = base[h] + slope(h) * z; }
    }

    /** Hits of one event: layer index, wire azimuth, doca. */
    private static final class Hits {
        final List<Integer> L = new ArrayList<>();
        final List<Double> wphi = new ArrayList<>(), doca = new ArrayList<>();

        /** a hit of helix (phi0, kappa, vz, t) on layer l, its wire delta (rad) off the track azimuth. */
        Hits add(double phi0, double k, double vz, double t, int l, double delta) {
            double R = Pass2Config.RAD_L[l], a = Math.asin(k * R / 2), z = vz + t * 2 * a / k;
            L.add(l);
            wphi.add(phi0 + a + delta - SLOPE[l] * z - OFFS[l]);
            doca.add(R * Math.abs(delta));
            return this;
        }

        Hits helix(double phi0, double k, double vz, double t, int... layers) {
            for (int i = 0; i < layers.length; i++) add(phi0, k, vz, t, layers[i], i % 2 == 0 ? 0.006 : -0.006);
            return this;
        }

        Pass2Engine.Result run(EventContext ctx) {
            int n = L.size();
            int[] l = new int[n];
            double[] w = new double[n], d = new double[n];
            boolean[] av = new boolean[n];
            for (int i = 0; i < n; i++) { l[i] = L.get(i); w[i] = wphi.get(i); d[i] = doca.get(i); av[i] = true; }
            return new Pass2Engine().runChain(new LinearWires(l, w), d, av, ctx);
        }
    }

    /** in-time ATOF bar hit of helix (phi0, kappa, vz, t) at R 77 mm: {time, x, y, z, energy, clusterid, component}. */
    private static double[] atof(double phi0, double k, double vz, double t, int cid) {
        double R = 77, a = Math.asin(k * R / 2), ph = phi0 + a;
        return new double[] {5.0, R * Math.cos(ph), R * Math.sin(ph), vz + t * 2 * a / k, 1.0, cid, 10};
    }

    @Test
    public void helixRecovered() {
        // wires on the track (doca 0): with nonzero docas on alternating sides a mirrored helix fits as well
        double k = 0.005;
        Hits h = new Hits();
        for (int l = 0; l < 6; l++) h.add(0.7, k, 0, 0.25, l, 0.0);
        Pass2Engine.Result r = h.run(EventContext.EMPTY);
        assertEquals(1, r.accepted().size());
        Pass2Candidate c = r.accepted().get(0);
        assertEquals('A', c.seed);
        assertEquals(6, c.hits.length);
        assertEquals("ok", c.status);
        assertEquals(k, c.params()[1], 1e-6 * k);
    }

    @Test
    public void minHits() {
        double phi0 = -1.2, k = 0.004, t = 0.3;
        Hits h = new Hits().helix(phi0, k, 0, t, 1, 3, 5, 7);
        EventContext ctx = new EventContext(0.0, new double[][] {atof(phi0, k, 0, t, 1)}, 0, 0, false);
        assertTrue(h.run(ctx).accepted().isEmpty());
    }

    @Test
    public void aNeeds5Layers() {
        double phi0 = 2.0, k = 0.006;
        Hits h = new Hits().helix(phi0, k, 0, 0.25, 0, 2, 4, 6).add(phi0, k, 0, 0.25, 6, 0.012);   // 5 hits, 4 layers
        Pass2Engine.Result r = h.run(EventContext.EMPTY);
        assertTrue(r.accepted().isEmpty());
        assertFalse(r.all().isEmpty());
        for (Pass2Candidate c : r.all()) { assertEquals('A', c.seed); assertEquals(4, c.nlay); assertEquals(5, c.hits.length); assertEquals("cand", c.status); }
    }

    @Test
    public void sNeedsElectron() {
        double phi0 = 0.3, k = 0.005, t = 0.25;
        Hits h = new Hits().helix(phi0, k, 0, t, 0, 1, 2, 3, 4, 5, 6, 7);
        EventContext noEle = new EventContext(Double.NaN, new double[][] {atof(phi0, k, 0, t, 1)}, 0, 0, false);
        Pass2Engine.Result r = h.run(noEle);
        for (Pass2Candidate c : r.all()) assertEquals('A', c.seed);
        assertEquals(1, r.accepted().size());
        EventContext ele = new EventContext(0.0, noEle.atof(), 0, 0, false);
        assertEquals('S', h.run(ele).accepted().get(0).seed);
    }

    @Test
    public void sSeedAwayFromTheOrigin() {
        double phi0 = 0.3, k = 0.005, t = 0.25, vz = -120;
        Hits h = new Hits().helix(phi0, k, vz, t, 0, 1, 2, 3, 4, 5, 6, 7);
        Pass2Engine.Result r = h.run(new EventContext(vz, new double[][] {atof(phi0, k, vz, t, 1)}, 0, 0, false));
        assertEquals(1, r.accepted().size());
        assertEquals('S', r.accepted().get(0).seed);
        assertEquals(8, r.accepted().get(0).hits.length);
    }

    @Test
    public void arbiterDisjoint() {
        // two helices crossing at layer 0 (R 32 mm, t = 0 so the wire azimuth does not depend on z); both ATOF clusters
        // see both tracks inside their roads, so candidates overlap and the arbiter has to resolve the shared hits
        double k1 = 0.002, k2 = 0.012, p1 = 0.5;
        double p2 = p1 + Math.asin(k1 * 16) - Math.asin(k2 * 16);
        Hits h = new Hits().add(p1, k1, 0, 0, 0, 0.006);
        for (int l = 1; l < 8; l++) h.add(p1, k1, 0, 0, l, -0.006);
        for (int l = 1; l < 8; l++) h.add(p2, k2, 0, 0, l, 0.006);
        EventContext ctx = new EventContext(0.0, new double[][] {atof(p1, k1, 0, 0, 1), atof(p2, k2, 0, 0, 2)}, 0, 0, false);
        Pass2Engine.Result r = h.run(ctx);
        assertEquals(2, r.accepted().size());
        Set<Integer> seen = new HashSet<>();
        int nh = 0;
        for (Pass2Candidate c : r.accepted()) {
            for (int i : c.hits) assertTrue("accepted candidates share a hit", seen.add(i));
            nh += c.hits.length;
            assertTrue(c.hits.length >= 5 && c.nlay >= 4);
        }
        assertEquals(15, nh);
        boolean lost = false;
        for (Pass2Candidate c : r.all()) lost |= c.shared > 0;
        assertTrue("a candidate lost hits to an accepted one", lost);
    }

    @Test
    public void wrapRange() {
        assertEquals(-Math.PI, Pass2Engine.wrap(Math.PI), 0);
        assertEquals(0.5, Pass2Engine.wrap(0.5 + 2 * Math.PI), 1e-15);
        assertEquals(-0.5, Pass2Engine.wrap(-0.5 - 6 * Math.PI), 1e-14);
    }
}
