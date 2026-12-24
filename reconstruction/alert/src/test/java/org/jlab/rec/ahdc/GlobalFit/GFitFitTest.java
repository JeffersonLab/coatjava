package org.jlab.rec.ahdc.GlobalFit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** LevMar and GlobalTrackFitter on a toy track: noiseless hits of a known state must give that state back. */
public class GFitFitTest {

	private static final GFitConfig CFG = GFitConfig.stockDefault().withBeam(GFitToy.BEAM_X, 0.0);

	private static void assertNearTruth(String what, double[] u, double[] truth) {
		assertEquals(what + " d0", truth[0], u[0], 0.5);
		assertEquals(what + " phi0", truth[1], u[1], 0.01);
		assertEquals(what + " ln p", truth[2], u[2], 0.03);
		assertEquals(what + " z0", truth[3], u[3], 3.0);
		assertEquals(what + " theta", truth[4], u[4], 0.03);
	}

	/** the Levenberg-Marquardt loop on the five state parameters, from a displaced start. */
	@Test
	public void levMarRecoversTruth() {
		CellGeometry geo = GFitToy.geometry();
		Propagator prop = GFitToy.propagator(CFG);
		double[] truth = GFitToy.truth();
		GFitTrack t = GFitToy.track(prop, geo, truth, 0.0, null, truth[1], 0.4, truth[4], truth[3]);
		TrackCost tc = new TrackCost(prop, geo, CFG);
		GFitWorkspace ws = new GFitWorkspace(64);
		tc.loadHits(t, ws);
		double[] th0 = new double[GFitWorkspace.NPL];
		double[] u = truth.clone();
		u[0] = 0.2; u[1] += 0.01; u[2] += 0.04; u[3] += 1.0; u[4] += 0.02;
		double f0 = tc.cost(u, 1, 5, false, GFitToy.ZE, th0, ws);
		double f = new LevMar(tc, CFG).run(u, 1, 5, GFitToy.ZE, th0, 80, ws);
		assertTrue("cost " + f + " from " + f0, f < f0);
		assertEquals(f, tc.cost(u, 1, 5, false, GFitToy.ZE, th0, ws), 1e-9 * Math.max(1.0, f));
		assertTrue(ws.lmIt > 0 && ws.lmIt <= 80);
		assertTrue(LevMar.inb(u));
		assertNearTruth("LM", u, truth);
	}

	/** the full search (start grid, helix prefit, propagation fit, flips, covariance) on noiseless toy hits. */
	@Test
	public void fitterRecoversTruth() {
		CellGeometry geo = GFitToy.geometry();
		Propagator prop = GFitToy.propagator(CFG);
		double[] truth = GFitToy.truth();
		GFitTrack t = GFitToy.track(prop, geo, truth, 0.0, null, truth[1] + 0.03, 0.46, truth[4] + 0.05, truth[3]);
		assertTrue("hits " + t.nHits(), t.nHits() >= 5);
		GlobalTrackFitter fitter = new GlobalTrackFitter(new TrackCost(prop, geo, CFG), prop, geo, CFG);
		GFitWorkspace ws = new GFitWorkspace(64);
		GFitResult out = new GFitResult(64);
		fitter.fit(t, GFitToy.emptyEvent(), GFitToy.silentAtofTable(), false, ws, out);
		assertTrue("status " + out.status, out.status == 0 || out.status == 1);
		assertTrue(out.nstart >= 1);
		assertNearTruth("fit", out.u, truth);
		assertEquals(0.4, out.p(), 0.4 * 0.04);
		assertEquals(85.0, Math.toDegrees(out.u[4]), 2.0);
		assertTrue(Double.isFinite(out.cost));
		assertEquals(t.nHits(), out.nh);
		for (int k = 0; k < out.nh; k++) {
			assertEquals(0, out.hitKind[k]);
			assertEquals(t.hrow[k], out.hitRow[k]);
			assertEquals(t.hg[k], out.hitWire[k]);
			assertEquals("residual of hit " + k, t.hm[k], Math.abs(out.hitD[k]), 0.4);
		}
		// covariance: finite, symmetric, positive variances of the five state parameters
		for (int j = 0; j < 5; j++) {
			assertTrue(out.cov[j * GFitConfig.NPAR + j] > 0.0);
			for (int m = 0; m < 5; m++)
				assertEquals(out.cov[j * GFitConfig.NPAR + m], out.cov[m * GFitConfig.NPAR + j], 1e-9 * Math.max(1.0, Math.abs(out.cov[j * GFitConfig.NPAR + m])));
		}
		// quality summary of the noiseless hits
		assertEquals(t.nHits(), out.nCleanHits);
		if (out.status == 0) assertTrue("rms pull " + out.rmsPull, out.rmsPull < 1.5);
		assertEquals(0, out.flags & GFitResult.FLAG_QUALITY_FAIL);
	}

	/** the other polarity of the solenoid: with the field sign of the run in the helix model the fit finds the same proton. */
	@Test
	public void fitterRecoversTruthWithTheOtherPolarity() {
		GFitConfig cfg = CFG.withBz(-CFG.bz());
		CellGeometry geo = GFitToy.geometry();
		Propagator prop = GFitToy.propagator(cfg);
		double[] truth = GFitToy.truth();
		GFitTrack t = GFitToy.track(prop, geo, truth, 0.0, null, truth[1] + 0.03, 0.46, truth[4] + 0.05, truth[3]);
		GFitResult out = new GFitResult(64);
		new GlobalTrackFitter(new TrackCost(prop, geo, cfg), prop, geo, cfg)
			.fit(t, GFitToy.emptyEvent(), GFitToy.silentAtofTable(), false, new GFitWorkspace(64), out);
		assertEquals(0, out.status);
		assertNearTruth("fit", out.u, truth);
	}

	@Test
	public void tooFewHitsGiveStatus2() {
		CellGeometry geo = GFitToy.geometry();
		Propagator prop = GFitToy.propagator(CFG);
		double[] truth = GFitToy.truth();
		GFitTrack full = GFitToy.track(prop, geo, truth, 0.0, null, truth[1], 0.4, truth[4], truth[3]);
		GFitTrack two = new GFitTrack(0, java.util.Arrays.copyOf(full.hg, 2), java.util.Arrays.copyOf(full.hm, 2),
			java.util.Arrays.copyOf(full.hsig, 2), java.util.Arrays.copyOf(full.hh, 2), new int[2], new int[2], new int[] {0, 1},
			truth[1], 0.4, truth[4], truth[3]);
		GlobalTrackFitter fitter = new GlobalTrackFitter(new TrackCost(prop, geo, CFG), prop, geo, CFG);
		GFitResult out = new GFitResult(64);
		fitter.fit(two, GFitToy.emptyEvent(), GFitToy.silentAtofTable(), false, new GFitWorkspace(64), out);
		assertEquals(2, out.status);
	}

	@Test
	public void argsortMatchesAStableOrderOnDistinctValues() {
		java.util.Random rnd = new java.util.Random(3);
		int n = 200;
		double[] v = new double[n];
		for (int i = 0; i < n; i++) v[i] = rnd.nextDouble();
		v[17] = Double.NaN;
		int[] ord = new int[n], tmp = new int[n];
		GlobalTrackFitter.argsortQuick(v, n, ord, tmp);
		assertEquals(17, ord[n - 1]);      // NaN sorts last
		for (int i = 1; i < n - 1; i++) assertTrue(v[ord[i - 1]] <= v[ord[i]]);
	}

	/** outlier pruning drops the (at most two) hits beyond the pull cut, worst first, and keeps the rest in order. */
	@Test
	public void pruneOutliersDropsWorstHits() {
		int n = 7;
		int[] hg = new int[n], rows = new int[n], zeros = new int[n];
		double[] hm = new double[n], sig = new double[n], half = new double[n];
		GFitResult prev = new GFitResult(16);
		for (int i = 0; i < n; i++) {
			hg[i] = 10 * i; rows[i] = i; hm[i] = 1.0; sig[i] = 0.2; half[i] = 2.0;
			prev.hitKind[i] = 0; prev.hitRow[i] = i; prev.hitD[i] = 1.0;
		}
		prev.hitD[3] = 2.0;       // pull 5
		prev.hitD[5] = 1.9;       // pull 4.5
		prev.nh = n;
		GFitTrack t = new GFitTrack(0, hg, hm, sig, half, zeros, zeros.clone(), rows, 0.0, 0.4, 1.5, 0.0);
		GFitConfig cfg = GFitConfig.highRateDefault().withBeam(GFitToy.BEAM_X, 0.0);
		GFitTrack p = GlobalTrackFitter.pruneOutliers(t, prev, cfg);
		assertEquals(n - 2, p.nHits());
		assertEquals(0, p.hrow[0]);
		assertEquals(1, p.hrow[1]);
		assertEquals(2, p.hrow[2]);
		assertEquals(4, p.hrow[3]);
		assertEquals(6, p.hrow[4]);
		// only one hit beyond the cut: only that one goes
		prev.hitD[5] = 1.0;
		GFitTrack q = GlobalTrackFitter.pruneOutliers(t, prev, cfg);
		assertEquals(n - 1, q.nHits());
		for (int i = 0; i < q.nHits(); i++) assertTrue(q.hrow[i] != 3);
		// without a hit beyond the cut nothing changes
		prev.hitD[3] = 1.0;
		assertTrue(GlobalTrackFitter.pruneOutliers(t, prev, cfg) == t);
	}

	/** the clean-hit gate sets FLAG_QUALITY_FAIL without changing the status of the fit. */
	@Test
	public void qualityGateFlagsWithoutChangingStatus() {
		int n = 6;
		int[] hg = {0, 1, 2, 3, 4, 5}, hrow = {0, 1, 2, 3, 4, 5}, hism = new int[n], hcls = {0, 1, 2, 3, 4, 5};
		double[] hm = {1.0, 1.0, 1.0, 1.0, 1.0, 3.0}, hsig = new double[n], hh = new double[n];
		java.util.Arrays.fill(hsig, 0.4);
		java.util.Arrays.fill(hh, 2.0);
		GFitTrack trk = new GFitTrack(1, hg, hm, hsig, hh, hism, hcls, hrow, 0.1, 0.3, 1.4, 0.0);
		GFitResult res = new GFitResult(10);
		res.status = 0; res.nh = n;
		for (int i = 0; i < n; i++) {
			res.hitKind[i] = 0; res.hitRow[i] = i;
			res.hitD[i] = 1.0;      // row 5: residual 2.0 mm, pull 5 beyond the 2.3 cut
		}
		GFitConfig hr = GFitConfig.highRateDefault();
		CellGeometry geo = GFitToy.geometry();
		Propagator prop = GFitToy.propagator(hr);
		GlobalTrackFitter fitter = new GlobalTrackFitter(new TrackCost(prop, geo, hr), prop, geo, hr);
		GFitWorkspace ws = new GFitWorkspace(16);
		ws.atof.ncand = 0;
		fitter.evaluateWireQuality(trk, new GFitEvent(), true, ws, res);
		assertEquals(0, res.status);
		assertEquals(5, res.nCleanHits);
		assertTrue((res.flags & GFitResult.FLAG_QUALITY_FAIL) != 0);      // fewer than 6 clean hits and no wedge match
	}
}
