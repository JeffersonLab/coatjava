package org.jlab.rec.ahdc.GlobalFit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Random;
import org.junit.Test;

/** HitTerm (dbox, closest approach of a node table) and TrackCost on a toy track. */
public class GFitCostTest {

	private static final int NPAR = GFitWorkspace.NPAR;

	// ---- HitTerm.dbox

	private static double dboxC(double d, double doca, double sig, double h, GFitConfig cfg) {
		double[] o = new double[3];
		HitTerm.dbox(d, doca, sig, h, cfg, o);
		return o[0];
	}

	@Test
	public void dboxDerivativesAndShape() {
		GFitConfig cfg = GFitConfig.stockDefault();
		double h = 2.5, sig = 0.2, step = 1e-5;
		double[] o = new double[3], a = new double[3], b = new double[3];
		for (double[] dc : new double[][] {{1.15, 1.2}, {-0.6, 0.5}, {2.3, 2.3}, {-2.45, 2.4}, {0.05, 0.1}}) {
			double d = dc[0], doca = dc[1];
			HitTerm.dbox(d, doca, sig, h, cfg, o);
			HitTerm.dbox(d + step, doca, sig, h, cfg, a);
			HitTerm.dbox(d - step, doca, sig, h, cfg, b);
			assertEquals("dc/dd at " + d, (a[0] - b[0]) / (2 * step), o[1], 1e-5 * Math.max(1.0, Math.abs(o[1])));
			assertEquals("d2c/dd2 at " + d, (a[1] - b[1]) / (2 * step), o[2], 1e-4 * Math.max(1.0, Math.abs(o[2])));
		}
		// the drift distance is a distance: the cost is even in d and smallest when |d| matches it
		assertEquals(dboxC(0.8, 1.0, sig, h, cfg), dboxC(-0.8, 1.0, sig, h, cfg), 1e-12);
		assertTrue(dboxC(1.0, 1.0, sig, h, cfg) < dboxC(1.3, 1.0, sig, h, cfg));
		assertTrue(dboxC(1.0, 1.0, sig, h, cfg) < dboxC(0.6, 1.0, sig, h, cfg));
		// outside the cell (|d| > h) is penalised against inside
		assertTrue(dboxC(3.5, 3.5, sig, h, cfg) > dboxC(2.0, 2.0, sig, h, cfg) + 5.0);
		// the Cauchy part saturates at the clip value
		double far = dboxC(0.0, 2.0, sig, h, cfg), farther = dboxC(0.0, 2.4, sig, h, cfg);
		assertEquals(far, farther, 1e-6);
		// a non-finite prediction has no derivative
		HitTerm.dbox(Double.NaN, 1.0, sig, h, cfg, o);
		assertEquals(0.0, o[1], 0.0);
		assertEquals(0.0, o[2], 0.0);
		assertTrue(Double.isFinite(o[0]));
	}

	// ---- HitTerm.pca1

	/** nodes of a straight track along +x at y = z = 0 (spacing 4 mm) against a wire along y at x = 20, z = 3. */
	private static double[] lineNodes(int n) {
		double[] a = new double[n * GFitWorkspace.NC];
		for (int i = 0; i < n; i++) {
			int o = i * GFitWorkspace.NC;
			a[o] = 4.0 * i; a[o + 1] = 4.0 * i; a[o + 4] = 1.0;
		}
		return a;
	}

	@Test
	public void pca1OfStraightLine() {
		int n = 11;
		double[] a = lineNodes(n);
		double[] wo = {20.0, -10.0, 3.0}, we = {20.0, 10.0, 3.0};
		double[] gs = new double[n], ds = new double[n], r = new double[11];
		int f = HitTerm.pca1(a, n, wo, we, 0, gs, ds, r);
		assertEquals(0, f);
		assertEquals(3.0, Math.abs(r[0]), 1e-9);
		assertEquals(-3.0, r[0], 1e-9);    // sign D . (T x U), T x U = +z, D has dz = -3
		assertEquals(20.0, r[1], 1e-9);
		assertEquals(0.0, r[2], 1e-9);
		assertEquals(0.0, r[3], 1e-9);
		assertEquals(20.0, r[10], 1e-9);
		// the same wire displaced to +z flips the sign
		double[] wo2 = {20.0, -10.0, -3.0}, we2 = {20.0, 10.0, -3.0};
		f = HitTerm.pca1(a, n, wo2, we2, 0, gs, ds, r);
		assertEquals(0, f);
		assertEquals(3.0, r[0], 1e-9);
		// the closest point lies beyond the end of the wire: flag 2
		double[] wo3 = {20.0, 5.0, 3.0}, we3 = {20.0, 25.0, 3.0};
		f = HitTerm.pca1(a, n, wo3, we3, 0, gs, ds, r);
		assertTrue((f & 2) != 0);
		// a wire the track does not reach: flag 1
		double[] wo4 = {100.0, -10.0, 3.0}, we4 = {100.0, 10.0, 3.0};
		f = HitTerm.pca1(a, n, wo4, we4, 0, gs, ds, r);
		assertTrue((f & 1) != 0);
		// fewer than two nodes
		f = HitTerm.pca1(a, 1, wo, we, 0, gs, ds, r);
		assertEquals(1, f);
		assertTrue(Double.isNaN(r[0]));
	}

	// ---- TrackCost

	private static final GFitConfig CFG = GFitConfig.stockDefault().withBeam(GFitToy.BEAM_X, 0.0);

	private static TrackCost toyCost(CellGeometry geo) {
		return new TrackCost(GFitToy.propagator(CFG), geo, CFG);
	}

	private static GFitTrack toyTrack(CellGeometry geo, double sigma, Random smear) {
		double[] u = GFitToy.truth();
		return GFitToy.track(GFitToy.propagator(CFG), geo, u, sigma, smear, u[1], 0.4, u[4], u[3]);
	}

	@Test
	public void toyTrackHasHitsInSeveralLayers() {
		CellGeometry geo = GFitToy.geometry();
		GFitTrack t = toyTrack(geo, 0.0, null);
		assertTrue("hits " + t.nHits(), t.nHits() >= 5);
		int prevLayer = -1;
		for (int k = 0; k < t.nHits(); k++) {
			int li = geo.layerOf(t.hg[k]);
			assertTrue(li > prevLayer);
			prevLayer = li;
			assertTrue(t.hm[k] >= 0.0 && t.hm[k] < 0.85 * geo.half[t.hg[k]]);
		}
	}

	@Test
	public void loadHitsFillsTheWorkspace() {
		CellGeometry geo = GFitToy.geometry();
		TrackCost tc = toyCost(geo);
		GFitTrack t = toyTrack(geo, 0.0, null);
		GFitWorkspace ws = new GFitWorkspace(64);
		tc.loadHits(t, ws);
		assertEquals(t.nHits(), ws.nh);
		for (int k = 0; k < ws.nh; k++) {
			int g = t.hg[k];
			assertEquals(g, ws.lg[k]);
			assertEquals(geo.layerOf(g), ws.lli[k]);
			assertEquals(g - geo.layoff[ws.lli[k]], ws.lw[k]);
			assertEquals(t.hm[k], ws.lm[k], 0.0);
			assertEquals(t.hsig[k], ws.lsig[k], 0.0);
			assertEquals(t.hh[k], ws.lh[k], 0.0);
			assertEquals(-1.0, ws.sarc[k], 0.0);
		}
		assertEquals(0, ws.lg[ws.nh]);
		assertEquals(1.0, ws.lsig[ws.nh], 0.0);
	}

	/** noiseless hits: the closest approaches at the truth reproduce the drift distances and the cost is a minimum there. */
	@Test
	public void costIsLowestAtTruth() {
		CellGeometry geo = GFitToy.geometry();
		TrackCost tc = toyCost(geo);
		GFitTrack t = toyTrack(geo, 0.0, null);
		GFitWorkspace ws = new GFitWorkspace(64);
		tc.loadHits(t, ws);
		double[] u = GFitToy.truth(), th0 = new double[GFitWorkspace.NPL];
		double f0 = tc.cost(u, 1, 5, false, GFitToy.ZE, th0, ws);
		for (int k = 0; k < ws.nh; k++) assertEquals("hit " + k, t.hm[k], Math.abs(ws.D[k]), 1e-9);
		assertEquals(0.0, ws.fZ, 1e-12);
		assertEquals(0.0, ws.fD0, 1e-12);
		for (int j : new int[] {1, 2, 4}) {
			for (double sgn : new double[] {-1.0, 1.0}) {
				double[] v = u.clone();
				v[j] += sgn * (j == 2 ? 0.1 : j == 4 ? 0.3 : 0.03);   // theta acts only through the weak stereo angle
				double f = tc.cost(v, 1, 5, false, GFitToy.ZE, th0, ws);
				assertTrue("param " + j + " sign " + sgn + ": " + f + " vs " + f0, f > f0 + 1.0);
			}
		}
		double[] v = u.clone();
		v[3] += 20.0;
		assertTrue(tc.cost(v, 1, 5, false, GFitToy.ZE, th0, ws) > f0 + 1.0);
	}

	/** with smeared hits the truth still beats a state with the momentum 20 percent off. */
	@Test
	public void smearedHitsStillPreferTruth() {
		CellGeometry geo = GFitToy.geometry();
		TrackCost tc = toyCost(geo);
		GFitTrack t = toyTrack(geo, 0.1, new Random(2024));
		GFitWorkspace ws = new GFitWorkspace(64);
		tc.loadHits(t, ws);
		double[] u = GFitToy.truth(), th0 = new double[GFitWorkspace.NPL];
		double f0 = tc.cost(u, 1, 5, false, GFitToy.ZE, th0, ws);
		u[2] += 0.2;
		assertTrue(tc.cost(u, 1, 5, false, GFitToy.ZE, th0, ws) > f0);
	}

	/** gradient of cost(want) against central differences of the cost, Hessians symmetric. */
	@Test
	public void gradientMatchesFiniteDifferences() {
		CellGeometry geo = GFitToy.geometry();
		TrackCost tc = toyCost(geo);
		GFitTrack t = toyTrack(geo, 0.0, null);
		GFitWorkspace ws = new GFitWorkspace(64);
		tc.loadHits(t, ws);
		double[] u = GFitToy.truth(), th0 = new double[GFitWorkspace.NPL];
		u[1] += 0.004;
		u[2] += 0.01;
		u[4] += 0.01;
		u[0] = 0.1;
		tc.cost(u, 1, 5, true, GFitToy.ZE, th0, ws);
		double[] g = ws.g.clone();
		for (int j = 0; j < 5; j++) {
			double hs = j == 0 || j == 3 ? 1e-3 : 1e-4;
			double[] up = u.clone(), um = u.clone();
			up[j] += hs;
			um[j] -= hs;
			double fd = (tc.cost(up, 1, 5, false, GFitToy.ZE, th0, ws) - tc.cost(um, 1, 5, false, GFitToy.ZE, th0, ws)) / (2 * hs);
			assertEquals("param " + j, fd, g[j], 0.02 * Math.abs(fd) + 0.05);
		}
		tc.cost(u, 1, 5, true, GFitToy.ZE, th0, ws);
		for (int j = 0; j < 5; j++)
			for (int m = 0; m < 5; m++) {
				assertEquals(ws.hc[j * NPAR + m], ws.hc[m * NPAR + j], 1e-12);
				assertEquals(ws.he[j * NPAR + m], ws.he[m * NPAR + j], 1e-12);
			}
		for (int j = 0; j < 5; j++) assertTrue(ws.hc[j * NPAR + j] > 0.0);
	}

	/** the helix model (imodel 0) and the propagation agree on the closest approaches to a few percent of a pitch at the same state. */
	@Test
	public void helixAndPropagatorModelsAgree() {
		CellGeometry geo = GFitToy.geometry();
		TrackCost tc = toyCost(geo);
		GFitTrack t = toyTrack(geo, 0.0, null);
		GFitWorkspace ws = new GFitWorkspace(64);
		tc.loadHits(t, ws);
		double[] u = GFitToy.truth(), th0 = new double[GFitWorkspace.NPL];
		tc.predict(u, 1, 5, false, false, th0, ws);
		double[] dProp = java.util.Arrays.copyOf(ws.D, ws.nh);
		tc.predict(u, 0, 5, false, false, th0, ws);
		for (int k = 0; k < ws.nh; k++) assertEquals("hit " + k, Math.abs(dProp[k]), Math.abs(ws.D[k]), 0.3);
	}
}
