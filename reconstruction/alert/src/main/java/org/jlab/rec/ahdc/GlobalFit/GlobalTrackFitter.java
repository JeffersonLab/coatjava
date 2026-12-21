package org.jlab.rec.ahdc.GlobalFit;

import java.util.Arrays;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Global track fit of one track for the configuration in use (propagation model,
 * dbox hit term, no missing wires, no added hits, ATOF position term on), with the start grid,
 * the outer theta0 passes, the near-wire flips, the covariance 2 H^-1 of the exact Hessian by
 * eigen decomposition and the status, flag and counter rules. The search order is (the
 * grid starts plus the seed start, helix prefit, outer passes, flips); with the high-rate settings it is followed by the
 * IRLS outlier pruning, the ATOF reattach and the clean-hit quality gate. Immutable and thread safe; every
 * scratch array of the fit proper is in the {@link GFitWorkspace} (the outlier pruning and the bar filter allocate small
 * per-track arrays). Any exception inside a track gives status 4 and is logged at FINE.
 */
public final class GlobalTrackFitter {

	private static final Logger LOGGER = Logger.getLogger(GlobalTrackFitter.class.getName());

	private static final int NPAR = GFitWorkspace.NPAR, NPL = GFitWorkspace.NPL;
	/** start modes: bit 1 = grid starts, bit 2 = seed start; both are used. */
	private static final int START_MODE = 3;
	/** maximum number of near-wire flips tried and number of outer theta0 passes. */
	private static final int N_FLIP = 2, N_PASS = 4;

	private final TrackCost cost;
	private final Propagator prop;
	private final CellGeometry geo;
	private final GFitConfig cfg;
	private final LevMar lm;
	private final double bzHelix, beamX, beamY, sigZ, tolCost;
	private final boolean zOn, atofOn;
	private final int maxit;
	private final double b0Pscale;

	/** The ATOF term (static class AtofTerm) needs the propagator and the grid the wire table, which TrackCost keeps private. */
	public GlobalTrackFitter(TrackCost cost, Propagator prop, CellGeometry geo, GFitConfig cfg) {
		this.cost = cost;
		this.prop = prop;
		this.geo = geo;
		this.cfg = cfg;
		this.lm = new LevMar(cost, cfg);
		bzHelix = cfg.bzHelix(); beamX = cfg.beamX(); beamY = cfg.beamY(); sigZ = cfg.sigZ(); tolCost = cfg.tolCost();
		zOn = cfg.zOn(); atofOn = cfg.atofOn();
		maxit = cfg.maxit(); b0Pscale = cfg.b0Pscale();
	}

	public GFitConfig cfg() { return cfg; }

	/**
	 * Fits one track into out (cleared first). tab is the ATOF position table, bankTimes selects the bank
	 * ATOF times. Runs the optional IRLS outlier pruning, ATOF reattach, and clean-hit quality summary. Never throws.
	 */
	public void fit(GFitTrack t, GFitEvent ev, AtofPositionTable tab, boolean bankTimes, GFitWorkspace ws, GFitResult out) {
		try {
			GFitTrack cur = t;
			ws.lastTrack = cur;
			fitSinglePass(cur, ev, tab, bankTimes, ws, out);
			if (cfg.irlsPullCut() > 0.0 && out.status == 0) {
				GFitTrack pruned = pruneOutliers(cur, out, cfg);
				if (pruned != cur) {
					cur = pruned;
					ws.lastTrack = cur;
					fitSinglePass(cur, ev, tab, bankTimes, ws, out);
				}
			}
			if (cfg.reattachAfterFit() && atofOn && out.status == 0) {
				int prevN = ws.atof.ncand;
				int prevFnone = ws.atof.fnone;
				boolean tassoc = tab.par()[AtofTerm.P_TASSOC] > 0.5;
				boolean save = ws.saveSnapshots;
				ws.saveSnapshots = false;
				int nn = prop.run(out.u, ws);
				ws.saveSnapshots = save;
				if (nn > 0) {
					Propagator.atofIntercepts(ws.out, nn, ws.regnode, ws.aux, prop.stack().rOut, ws.wireRec, 0);
					double pl = Math.atan2(ws.out[(nn - 1) * GFitWorkspace.NC + 2], ws.out[(nn - 1) * GFitWorkspace.NC + 1]);
					AtofTerm.attachWithIntercepts(ws.wireRec, pl, ev, tab.par(), tab.recalOffset(), tab.recalScale(), bankTimes, cfg, ws.atof);
					if (tassoc || ws.atof.ncand != prevN || ws.atof.fnone != prevFnone) {
						runSearch(cur, ev, ws, out);
					}
				}
			}
			evaluateWireQuality(cur, ev, bankTimes, ws, out);
		} catch (RuntimeException e) {
			LOGGER.log(Level.FINE, "global fit of track " + t.trackid + " failed", e);
			out.clear();
			out.status = 4;
		}
	}

	/** Single-pass fit without IRLS/reattach (also called directly by {@link HitRecovery} on augmented hit lists). */
	void fitSinglePass(GFitTrack t, GFitEvent ev, AtofPositionTable tab, boolean bankTimes, GFitWorkspace ws, GFitResult out) {
		try {
			ws.atofOn = atofOn;
			if (atofOn) AtofTerm.attach(t, ev, tab.par(), tab.recalOffset(), tab.recalScale(), bankTimes, prop, cfg, ws, ws.atof);
			runSearch(t, ev, ws, out);
			evaluateWireQuality(t, ev, bankTimes, ws, out);
		} catch (RuntimeException e) {
			LOGGER.log(Level.FINE, "global fit of track " + t.trackid + " failed", e);
			out.clear();
			out.status = 4;
		}
	}

	private void runSearch(GFitTrack t, GFitEvent ev, GFitWorkspace ws, GFitResult out) {
		core(t, ev, ws, out, START_MODE, N_FLIP);
	}

	/** Tag-blind iterative residual/waveform/dped pruning. Returns {@code cur} unchanged when no hit is dropped. */
	public static GFitTrack pruneOutliers(GFitTrack cur, GFitResult prev, GFitConfig cfg) {
		double pullCut = cfg.irlsPullCut();
		int nDropMax = cfg.irlsNDrop(), minKeep = cfg.irlsMinKeep();
		int nh = cur.nHits();
		if (!(pullCut > 0.0) || nDropMax <= 0 || prev.status != 0 || nh <= minKeep) return cur;
		double wft2Cut = cfg.irlsWft2PullCut();
		boolean dpedOn = cfg.irlsDpedOn() && cur.hdped != null;
		double dpMin = cfg.irlsDpedMin(), dpMax = cfg.irlsDpedMax();

		double[] scores = new double[nh];
		boolean[] bad = new boolean[nh];
		int nBad = 0;
		for (int i = 0; i < nh; i++) {
			int row = cur.hrow[i];
			double predD = Double.NaN;
			for (int k = 0; k < prev.nh; k++) {
				if (prev.hitKind[k] == 0 && prev.hitRow[k] == row && finite(prev.hitD[k])) {
					predD = prev.hitD[k];
					break;
				}
			}
			if (!finite(predD)) continue;
			double ares = Math.abs(Math.max(cur.hm[i], 0.0) - Math.abs(predD));
			double pl = ares / Math.max(cur.hsig[i], 1e-3);
			double sc = pl;
			boolean isBad = pl > pullCut;
			if (wft2Cut > 0.0 && cur.hwft != null && cur.hwft[i] == 2 && pl > wft2Cut) {
				isBad = true;
				sc += 1.0;
			}
			if (dpedOn && finite(cur.hdped[i]) && (cur.hdped[i] < dpMin || cur.hdped[i] > dpMax) && pl > 1.2) {
				isBad = true;
				sc += 1.5;
			}
			if (isBad) {
				bad[i] = true;
				scores[i] = sc;
				nBad++;
			}
		}
		if (nBad == 0) return cur;
		boolean[] keep = new boolean[nh];
		Arrays.fill(keep, true);
		int kept = nh, dropped = 0;
		while (dropped < nDropMax && kept > minKeep) {
			int worst = -1;
			double bestSc = -1.0;
			for (int i = 0; i < nh; i++) {
				if (keep[i] && bad[i] && scores[i] > bestSc) {
					bestSc = scores[i];
					worst = i;
				}
			}
			if (worst < 0) break;
			keep[worst] = false;
			dropped++;
			kept--;
		}
		if (dropped == 0) return cur;
		int[] hg = new int[kept], hism = new int[kept], hcls = new int[kept], hrow = new int[kept];
		double[] hm = new double[kept], hsig = new double[kept], hh = new double[kept];
		int[] hwft = cur.hwft != null ? new int[kept] : null;
		double[] hdped = cur.hdped != null ? new double[kept] : null;
		int q = 0;
		for (int i = 0; i < nh; i++) {
			if (!keep[i]) continue;
			hg[q] = cur.hg[i]; hm[q] = cur.hm[i]; hsig[q] = cur.hsig[i]; hh[q] = cur.hh[i];
			hism[q] = cur.hism[i]; hcls[q] = cur.hcls[i]; hrow[q] = cur.hrow[i];
			if (hwft != null) hwft[q] = cur.hwft[i];
			if (hdped != null) hdped[q] = cur.hdped[i];
			q++;
		}
		GFitTrack outTrack = new GFitTrack(cur.trackid, hg, hm, hsig, hh, hism, hcls, hrow, cur.seedPhi, cur.seedP, cur.seedTheta, cur.seedZ);
		outTrack.hwft = hwft; outTrack.hdped = hdped;
		return outTrack;
	}

	/** Tag-blind wire-hit quality summary & non-destructive FLAG_QUALITY_FAIL bit. */
	public void evaluateWireQuality(GFitTrack t, GFitEvent ev, boolean bankTimes, GFitWorkspace ws, GFitResult res) {
		res.flags &= ~GFitResult.FLAG_QUALITY_FAIL;
		if (res.status != 0) {
			res.nCleanHits = t.nHits();
			res.rmsPull = Double.NaN;
			return;
		}
		double cPull = cfg.cleanPullCut() > 0.0 ? cfg.cleanPullCut() : 2.3;
		double cRes = cfg.cleanResMax() > 0.0 ? cfg.cleanResMax() : 1.35;
		boolean dpedCheck = cfg.irlsDpedOn() && t.hdped != null;
		double dpMin = cfg.cleanDpedMin(), dpMax = cfg.cleanDpedMax();
		int cntClean = 0, nUsed = 0;
		double sumSq = 0.0;
		for (int i = 0; i < t.nHits(); i++) {
			int row = t.hrow[i];
			double predD = Double.NaN;
			for (int k = 0; k < res.nh; k++) {
				if (res.hitKind[k] == 0 && res.hitRow[k] == row && finite(res.hitD[k])) {
					predD = res.hitD[k];
					break;
				}
			}
			if (!finite(predD)) continue;
			double ares = Math.abs(Math.max(t.hm[i], 0.0) - Math.abs(predD));
			double pl = ares / Math.max(t.hsig[i], 1e-3);
			sumSq += pl * pl;
			nUsed++;
			boolean ok = pl <= cPull && ares <= cRes;
			if (dpedCheck && finite(t.hdped[i]) && (t.hdped[i] < dpMin || t.hdped[i] > dpMax)) ok = false;
			if (ok) cntClean++;
		}
		res.nCleanHits = cntClean;
		res.rmsPull = nUsed > 0 ? Math.sqrt(sumSq / nUsed) : Double.NaN;

		int minCh = cfg.minCleanHits(), minChNoW = cfg.minCleanHitsNoWedge();
		double maxRms = cfg.maxRmsPull();
		if (minCh <= 0 && minChNoW <= 0 && !(maxRms > 0.0)) return;
		boolean promptMatch = false;
		if (minChNoW > minCh && atofOn && ws.atof.ncand > 0) {
			AtofTerm.associate(res.u, prop, ws, ws.atof, ws.wireRec, ws.qualAssoc);
			int c = (int) ws.qualAssoc[3];
			if (ws.qualAssoc[2] > 0.5 && c >= 0) {
				double[] par = ws.atof.par;
				double[] times = bankTimes ? ev.tBank : ev.tFinal;
				double tPred = par[AtofTerm.P_TMODE] > 0.5 ? ws.wireRec[11] : ws.wireRec[10];
				double tStart = AtofTerm.timeSinceStart(times[ws.atof.crow[c]], ev);
				if (finite(tStart) && Math.abs(tStart - tPred - par[AtofTerm.P_TOFF]) < cfg.promptTwin()) promptMatch = true;
			}
		}
		int reqHits = minChNoW > minCh ? (promptMatch ? Math.max(minCh, 1) : minChNoW) : minCh;
		boolean fail = (reqHits > 0 && res.nCleanHits < reqHits) || (maxRms > 0.0 && (!finite(res.rmsPull) || res.rmsPull > maxRms));
		if (fail) res.flags |= GFitResult.FLAG_QUALITY_FAIL;
	}

	// ================================================================== one fit

	/** the final state of the fit of one track from the given start modes (bit 1 grid, bit 2 seed) and flip count. */
	private void core(GFitTrack t, GFitEvent ev, GFitWorkspace ws, GFitResult out, int smode, int nFlip) {
		out.clear();
		cost.loadHits(t, ws);
		final int nh = ws.nh;
		final int npar = NPAR;
		final double ze = ev.ze;
		final double[] th0f = ws.th0f;
		Arrays.fill(th0f, 0.0);
		if (nh < 3) {
			out.status = 2;
			return;
		}
		// ---- starts
		double[] starts = ws.starts;
		Arrays.fill(starts, 0.0);
		int nst = 0;
		if ((smode & 1) != 0) {
			int ns = grid(ze, t.seedPhi, ws);
			for (int j = 0; j < ns; j++) {
				for (int c = 0; c < 5; c++) starts[nst * NPAR + c] = ws.bestU[j * 5 + c];
				ws.startKind[nst] = 0;
				nst++;
			}
		}
		double seedP = t.seedP;
		if ((smode & 2) != 0 && seedP > 0.03 && !Double.isInfinite(seedP) && !Double.isNaN(seedP)) {
			int o = nst * NPAR;
			starts[o] = 0.0;
			starts[o + 1] = t.seedPhi;
			starts[o + 2] = Math.log(seedP * b0Pscale);
			starts[o + 3] = t.seedZ;
			starts[o + 4] = finite(t.seedTheta) ? t.seedTheta : Math.PI / 2;
			if (!finite(starts[o + 3])) starts[o + 3] = ze;
			ws.startKind[nst] = 1;
			nst++;
		}
		out.nstart = nst;
		// ---- fit each start (helix prefit first), keep minima
		final double[] minU = ws.minU, minF = ws.minF, u = ws.u;
		Arrays.fill(minU, 0.0);
		Arrays.fill(minF, 1e300);
		Arrays.fill(ws.minC, false);
		int nmin = 0, ntot = 0;
		for (int j = 0; j < nst; j++) {
			System.arraycopy(starts, j * NPAR, u, 0, NPAR);
			if (!LevMar.inb(u)) continue;
			for (int k = 0; k < nh; k++) ws.sarc[k] = -1.0;
			lm.run(u, 0, 5, ze, th0f, maxit, ws);
			ntot += ws.lmIt;
			boolean dup = false;
			for (int m = 0; m < nmin; m++) {     // identical helix minimum already refined
				double mx = Math.abs(minU[m * NPAR] - u[0]) / 0.05;
				mx = Math.max(mx, Math.abs(minU[m * NPAR + 1] - u[1]) / 1e-3);
				mx = Math.max(mx, Math.abs(minU[m * NPAR + 2] - u[2]) / 1e-3);
				mx = Math.max(mx, Math.abs(minU[m * NPAR + 3] - u[3]) / 0.5);
				mx = Math.max(mx, Math.abs(minU[m * NPAR + 4] - u[4]) / 1e-3);
				if (mx < 1.0 && minF[m] < 1e299) dup = true;
			}
			if (dup) continue;
			double F = outer(u, nh, ze, ws);
			ntot += ws.lmIt;
			System.arraycopy(u, 0, minU, nmin * NPAR, NPAR);
			minF[nmin] = F; ws.minC[nmin] = ws.lmConv; ws.minK[nmin] = ws.startKind[j];
			nmin++;
		}
		if (nmin == 0) {
			out.status = 4;
			return;
		}
		int ib = 0;      // argmin: the first NaN wins, otherwise the first smallest
		for (int m = 0; m < nmin; m++) {
			if (Double.isNaN(minF[m])) { ib = m; break; }
			if (minF[m] < minF[ib]) ib = m;
		}
		System.arraycopy(minU, ib * NPAR, u, 0, NPAR);
		double F = minF[ib];
		boolean conv = ws.minC[ib];
		out.startWon = ws.minK[ib];
		int flags = 0;
		// ---- near-wire flips: theta0 frozen at the chosen state
		cost.predict(u, 1, npar, false, false, th0f, ws);
		if (nFlip > 0) {
			double[] hs = ws.flipHs, d0 = ws.flipD0, jd0 = ws.flipJd0, cand = ws.flipCand, jd = ws.flipJd, w = ws.flipW;
			cost.cost(u, 1, npar, true, ze, th0f, ws);
			loadFlipState(ws, nh, npar);
			for (int k = 0; k < nh; k++) {
				cand[k] = 1e300;
				if (ws.lkind[k] != 2 && finite(d0[k]) && Math.abs(d0[k]) < Math.max(0.2, 0.5 * ws.lm[k]) && rowFinite(jd0, k, npar))
					cand[k] = Math.abs(d0[k]);
			}
			int nf = 0;
			double[] u2 = ws.u2;
			while (true) {
				int kk = 0;      // stable order: the first smallest candidate
				for (int k = 1; k < nh; k++) if (cand[k] < cand[kk]) kk = k;
				if (nf >= nFlip || cand[kk] >= 1e299) break;
				cand[kk] = 1e300;
				nf++;
				for (int j = 0; j < npar; j++) jd[j] = jd0[kk * NPAR + j];
				boolean fin = true;
				for (int j = 0; j < npar && fin; j++) for (int m = 0; m < npar; m++) if (!finite(hs[j * NPAR + m])) { fin = false; break; }
				if (!fin) break;
				for (int j = 0; j < npar; j++) for (int m = 0; m < npar; m++) ws.lmA[j * NPAR + m] = hs[j * NPAR + m];
				System.arraycopy(jd, 0, w, 0, npar);
				if (!SmallLinAlg.solve(ws.lmA, NPAR, npar, w, ws.piv)) throw new ArithmeticException("singular matrix in flip step");
				double den = 0.0;
				for (int j = 0; j < npar; j++) den += jd[j] * w[j];
				if (!(den > 0)) continue;
				System.arraycopy(u, 0, u2, 0, NPAR);
				for (int j = 0; j < npar; j++) u2[j] += w[j] * (-2.0 * d0[kk]) / den;
				if (!LevMar.inb(u2)) continue;
				double F2 = outer(u2, nh, ze, ws);
				boolean c2 = ws.lmConv;
				ntot += ws.lmIt;
				boolean won = F2 < F - 1e-6;
				cost.predict(won ? u2 : u, 1, npar, false, false, th0f, ws);      // restore theta0 of the current best state
				if (won) {
					System.arraycopy(u2, 0, u, 0, NPAR);
					F = F2; conv = c2; flags |= 8; out.startWon = 3;
					cost.cost(u, 1, npar, true, ze, th0f, ws);
					loadFlipState(ws, nh, npar);
				}
				if (nmin < GFitWorkspace.NMIN) {
					System.arraycopy(u2, 0, minU, nmin * NPAR, NPAR);
					minF[nmin] = F2; ws.minK[nmin] = 3; nmin++;
				}
			}
		}
		// ---- final evaluation, covariance, status
		cost.predict(u, 1, npar, false, false, th0f, ws);
		F = cost.cost(u, 1, npar, true, ze, th0f, ws);
		if (!(blockFinite(ws.he, npar) && blockFinite(ws.hc, npar) && finite(F))) {
			System.arraycopy(u, 0, out.u, 0, NPAR);
			out.cost = F;
			out.status = 4;
			return;
		}
		double[] ea = ws.eigA, ev_ = ws.eigV, ew = ws.eigW, iw = ws.eigIw;
		for (int j = 0; j < npar; j++) for (int m = 0; m < npar; m++) ea[j * NPAR + m] = ws.he[j * NPAR + m];
		SmallLinAlg.eigSym(ea, NPAR, npar, ew, ev_);
		double wmin = ew[0], wmax = ew[0];
		for (int j = 1; j < npar; j++) { wmin = Math.min(wmin, ew[j]); wmax = Math.max(wmax, ew[j]); }
		if (!(wmin > 1e-12 * (1e-12 > wmax ? 1e-12 : wmax))) {
			for (int j = 0; j < npar; j++) for (int m = 0; m < npar; m++) ea[j * NPAR + m] = ws.hc[j * NPAR + m];
			SmallLinAlg.eigSym(ea, NPAR, npar, ew, ev_);
			flags |= 4;
			wmax = ew[0];
			for (int j = 1; j < npar; j++) wmax = Math.max(wmax, ew[j]);
		}
		double cut = 1e-12 * (1e-12 > wmax ? 1e-12 : wmax);
		for (int j = 0; j < npar; j++) iw[j] = ew[j] > cut ? 1.0 / ew[j] : 0.0;
		double[] C = out.cov;
		for (int a = 0; a < npar; a++)
			for (int b = 0; b < npar; b++) {
				double s = 0.0;
				for (int j = 0; j < npar; j++) s += ev_[a * npar + j] * iw[j] * ev_[b * npar + j];
				C[a * NPAR + b] = 2.0 * s;
			}
		// distinct minima: |du| > 3 sigma in any state parameter
		double[] sg = ws.eigW;      // eigenvalues are no longer needed
		for (int j = 0; j < 5; j++) {
			double c = C[j * NPAR + j];
			sg[j] = Math.sqrt(1e-30 > c ? 1e-30 : c);
		}
		int nd = 1;
		double d2 = 1e300;
		for (int m = 0; m < nmin; m++) {
			if (minF[m] >= 1e299) continue;
			double mx = Math.abs(minU[m * NPAR] - u[0]) / sg[0];
			for (int j = 1; j < 5; j++) mx = Math.max(mx, Math.abs(minU[m * NPAR + j] - u[j]) / sg[j]);
			if (mx > 3.0) {
				nd++;
				d2 = Math.min(d2, minF[m] - F);
			}
		}
		out.nmin = nd;
		if (d2 < 1.0) flags |= 1;
		double p = Math.exp(u[2]), thd = u[4] * 180 / Math.PI;
		if (p < 0.12 || p > 1.0 || thd < 30 || thd > 150) flags |= 2;
		if (atofOn && ws.atof.fnone == 1) flags |= 32;      // ATOF_NONE
		int st = conv ? 0 : 1;
		boolean usedBad = false;
		for (int k = 0; k < nh; k++) if (ws.lkind[k] != 2 && (ws.PF[k] & 1) == 1) usedBad = true;
		int tfl = ws.tflag;
		if ((tfl & 1) == 1 || ((tfl & 4) == 4 && usedBad)) st = 3;
		boolean uf = true;
		for (int j = 0; j < npar; j++) if (!finite(u[j])) uf = false;
		if (!(finite(F) && uf)) st = 4;
		out.status = st; out.flags = flags; out.niter = ntot;
		System.arraycopy(u, 0, out.u, 0, NPAR);
		out.cost = F;
		out.dcost2 = d2 < 1e299 ? d2 : Double.NaN;
		for (int j = 0; j < NPL; j++) out.theta0[j] = th0f[j];
		int nhh = Math.min(nh, out.hitD.length);
		for (int k = 0; k < nhh; k++) {
			out.hitD[k] = ws.outH[3 * k + 1]; out.hitS[k] = ws.outH[3 * k + 2]; out.hitL[k] = ws.outH[3 * k];
			out.hitKind[k] = ws.lkind[k]; out.hitRow[k] = ws.lkind[k] != 2 ? ws.lrow[k] : -1; out.hitWire[k] = ws.lg[k];
		}
		out.nh = nhh;
	}

	private static boolean finite(double x) { return !(Double.isNaN(x) || Double.isInfinite(x)); }

	private static boolean blockFinite(double[] a, int n) {
		for (int j = 0; j < n; j++) for (int m = 0; m < n; m++) if (!finite(a[j * NPAR + m])) return false;
		return true;
	}

	private static boolean rowFinite(double[] a, int k, int n) {
		for (int j = 0; j < n; j++) if (!finite(a[k * NPAR + j])) return false;
		return true;
	}

	/** Hs = clipped Gauss-Newton matrix + 1e-9 on the diagonal, D0 and JD0 of the last cost(want). */
	private static void loadFlipState(GFitWorkspace ws, int nh, int npar) {
		for (int j = 0; j < npar; j++) for (int m = 0; m < npar; m++) ws.flipHs[j * NPAR + m] = ws.hc[j * NPAR + m];
		for (int j = 0; j < npar; j++) ws.flipHs[j * NPAR + j] += 1e-9;
		System.arraycopy(ws.D, 0, ws.flipD0, 0, nh);
		System.arraycopy(ws.JD, 0, ws.flipJd0, 0, nh * NPAR);
	}

	// ================================================================== outer passes

	/** theta0 frozen at the current state, LM, refresh; stops when theta0 changes by less than 1 % and the cost by less than tol_cost. ws.lmConv, ws.lmIt = total iterations. */
	private double outer(double[] u, int nh, double ze, GFitWorkspace ws) {
		double Fp = 1e300, F = 1e300;
		boolean conv = false;
		int ntot = 0;
		double[] th0f = ws.th0f;
		for (int ps = 0; ps < N_PASS; ps++) {
			cost.predict(u, 1, NPAR, false, false, ws.th0, ws);
			double ch = 0.0;
			for (int j = 0; j < NPL; j++) {
				if (ws.th0[j] > 0) ch = Math.max(ch, Math.abs(ws.th0[j] - th0f[j]) / ws.th0[j]);
				th0f[j] = ws.th0[j];
			}
			F = lm.run(u, 1, NPAR, ze, th0f, maxit, ws);
			conv = ws.lmConv;
			ntot += ws.lmIt;
			if (ps > 0 && ch < 0.01 && Math.abs(Fp - F) < tolCost) break;
			Fp = F;
		}
		ws.lmConv = conv;
		ws.lmIt = ntot;
		return F;
	}

	// ================================================================== start grid

	/**
	 * Coarse grid of 8 momenta x 13 polar angles x 5 azimuth offsets around the seed phi with the helix model and the dbox
	 * term, at z = ze; keeps the lowest costs whose theta differs by at least 10 degrees. Equal costs are not rare (every hit
	 * saturated in the dbox gives a plateau of exactly equal sums), so the tie order is fixed by the sort of
	 * {@link #argsortQuick}. Fills ws.bestU (5 per start), ws.bestF and returns the number of starts.
	 */
	private int grid(double ze, double b0phi, GFitWorkspace ws) {
		final int npv = 8, nth = 13;
		final double th0 = 30.0, dth = 10.0;
		final double[] y = ws.gridY, gf = ws.gridF, gu = ws.gridU, o = ws.o9, b3 = ws.box3;
		final int nh = ws.nh;
		int q = 0;
		for (int ip = 0; ip < npv; ip++) {
			double lp = Math.log(0.12) + ip * (Math.log(1.0) - Math.log(0.12)) / (npv - 1);
			for (int it = 0; it < nth; it++) {
				for (int jf = 0; jf < 5; jf++) {
					y[0] = 0.0; y[1] = b0phi + (jf - 2) * Math.PI / 180.0; y[2] = lp; y[3] = ze; y[4] = (th0 + dth * it) * Math.PI / 180.0;
					double F = 0.0;
					for (int k = 0; k < nh; k++) {
						if (ws.lkind[k] != 0) continue;
						double sd = HelixModel.hhit(y, geo.wo, geo.wu, ws.lg[k], bzHelix, beamX, beamY, o, -1.0, false, ws.jx5, ws.j53, ws.sArc1);
						HitTerm.dbox(sd, ws.lm[k], ws.lsig[k], ws.lh[k], cfg, b3);
						F += b3[0];
					}
					if (zOn) {
						double r = (y[3] - ze) / sigZ;
						F += r * r;
					}
					gf[q] = F;
					for (int c = 0; c < 5; c++) gu[q * 5 + c] = y[c];
					q++;
				}
			}
		}
		final int ng = q;
		int[] ord = ws.gridOrd;
		argsortQuick(gf, ng, ord, ws.gridTmp);
		final double sep = 10.0 * Math.PI / 180.0 - 1e-9;
		int nsel = 0;
		for (int a = 0; a < ng; a++) {
			if (nsel >= GFitWorkspace.NBEST) break;
			int i = ord[a];
			boolean ok = true;
			for (int j = 0; j < nsel; j++) {
				if (Math.abs(gu[i * 5 + 4] - ws.bestU[j * 5 + 4]) < sep) { ok = false; break; }
			}
			if (ok) {
				for (int c = 0; c < 5; c++) ws.bestU[nsel * 5 + c] = gu[i * 5 + c];
				ws.bestF[nsel] = gf[i];
				nsel++;
			}
		}
		return nsel;
	}

	/** sort order: NaN after every number. */
	private static boolean less(double a, double b) { return a < b || (Double.isNaN(b) && !Double.isNaN(a)); }

	private static void swap(int[] t, int i, int j) { int x = t[i]; t[i] = t[j]; t[j] = x; }

	/**
	 * Argsort of v[0..n) by a non-recursive quicksort with a partition stack and insertion sort below 15 elements,
	 * NaN ordered after every number. The sort is not stable, but its tie order is deterministic and fixed:
	 * saturated dbox plateaus decide which starts are tried, so the order must not depend on the platform sort.
	 * t receives the permutation of 0..n-1; stk is scratch for the partition stack (at least 200 ints).
	 */
	static void argsortQuick(double[] v, int n, int[] t, int[] stk) {
		for (int i = 0; i < n; i++) t[i] = i;
		if (n < 2) return;
		stk[0] = 0; stk[1] = n - 1;
		int sp = 1;
		while (sp > 0) {
			sp--;
			int low = stk[2 * sp], high = stk[2 * sp + 1];
			while (high - low >= 15) {
				int mid = (low + high) >> 1;
				if (less(v[t[mid]], v[t[low]])) swap(t, low, mid);
				if (less(v[t[high]], v[t[mid]])) swap(t, high, mid);
				if (less(v[t[mid]], v[t[low]])) swap(t, low, mid);
				double pivot = v[t[mid]];
				swap(t, high, mid);
				int i = low, j = high - 1;
				while (true) {
					while (i < high && less(v[t[i]], pivot)) i++;
					while (j >= low && less(pivot, v[t[j]])) j--;
					if (i >= j) break;
					swap(t, i, j);
					i++; j--;
				}
				swap(t, i, high);
				if (high - i > i - low) {     // the larger partition is pushed (when non-empty)
					if (high > i) { stk[2 * sp] = i + 1; stk[2 * sp + 1] = high; sp++; }
					high = i - 1;
				} else {
					if (i > low) { stk[2 * sp] = low; stk[2 * sp + 1] = i - 1; sp++; }
					low = i + 1;
				}
			}
			if (high > low) {
				for (int i = low + 1; i <= high; i++) {
					int k = t[i];
					double vk = v[k];
					int j = i;
					while (j > low && less(vk, v[t[j - 1]])) { t[j] = t[j - 1]; j--; }
					t[j] = k;
				}
			}
		}
	}
}
