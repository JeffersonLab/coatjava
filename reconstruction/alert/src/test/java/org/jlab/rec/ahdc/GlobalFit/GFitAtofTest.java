package org.jlab.rec.ahdc.GlobalFit;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

/** AtofTerm likelihood pieces, candidate attach and bar filter on synthetic ATOF rows and parameters. */
public class GFitAtofTest {

	private static final String[] SPATIAL = {"wz_len", "wz_sig", "wz_off", "row_w", "wphi_sig", "wphi_off", "bz_off", "bz_sig1",
		"bz_sig2", "bz_f2", "bphi_sig", "bphi_off", "eta_w", "eta_b", "rho_w", "rho_b"};
	private static final String[] TIME = {"off", "s1", "s2", "f2", "mlate", "slate", "flate", "fbg"};

	/** wedge time parameters: a 0.3 ns core, a 0.8 ns second Gaussian, a late tail and a flat background, window 1.5 ns. */
	private static double[] timePar() {
		double[] p = new double[AtofTerm.NP];
		p[AtofTerm.P_TOFF] = 0.1; p[AtofTerm.P_TS1] = 0.3; p[AtofTerm.P_TS2] = 0.8; p[AtofTerm.P_TF2] = 0.2;
		p[AtofTerm.P_TML] = 1.0; p[AtofTerm.P_TSL] = 0.6; p[AtofTerm.P_TFL] = 0.05; p[AtofTerm.P_TFB] = 0.02; p[AtofTerm.P_TWIN] = 1.5;
		return p;
	}

	private static double fd(java.util.function.DoubleUnaryOperator f, double x, double h) {
		return (f.applyAsDouble(x + h) - f.applyAsDouble(x - h)) / (2 * h);
	}

	// ---- pure functions

	@Test
	public void sstepIsASmoothStep() {
		assertEquals(0.0, Propagator.sstep(-1.0), 0.0);
		assertEquals(0.0, Propagator.sstep(0.0), 0.0);
		assertEquals(0.5, Propagator.sstep(0.5), 1e-15);
		assertEquals(1.0, Propagator.sstep(1.0), 0.0);
		assertEquals(1.0, Propagator.sstep(7.0), 0.0);
		double prev = -1.0;
		for (double x = 0.0; x <= 1.0; x += 0.05) {
			assertTrue(Propagator.sstep(x) >= prev);
			prev = Propagator.sstep(x);
		}
	}

	@Test
	public void wrapMapsToHalfOpenInterval() {
		assertEquals(0.3, AtofTerm.wrap(0.3), 1e-15);
		assertEquals(0.3, AtofTerm.wrap(0.3 + 2 * Math.PI), 1e-12);
		assertEquals(0.3, AtofTerm.wrap(0.3 - 6 * Math.PI), 1e-12);
		assertEquals(-Math.PI, AtofTerm.wrap(Math.PI), 1e-12);
		assertEquals(-Math.PI + 0.1, AtofTerm.wrap(Math.PI + 0.1), 1e-12);
		for (double x = -20.0; x < 20.0; x += 0.37) {
			double w = AtofTerm.wrap(x);
			assertTrue(w >= -Math.PI && w < Math.PI);
		}
	}

	@Test
	public void gaussianIsNormalisedWithConsistentDerivatives() {
		double s = 0.7, sum = 0.0, dx = 0.001;
		double[] o = new double[3];
		for (double r = -8.0; r <= 8.0; r += dx) {
			AtofTerm.gau(r, s, o);
			sum += o[0] * dx;
		}
		assertEquals(1.0, sum, 1e-6);
		AtofTerm.gau(0.0, s, o);
		assertEquals(1.0 / (s * Math.sqrt(2 * Math.PI)), o[0], 1e-15);
		assertEquals(0.0, o[1], 0.0);
		for (double r : new double[] {-1.3, 0.2, 0.9}) {
			AtofTerm.gau(r, s, o);
			double[] a = new double[3], b = new double[3];
			AtofTerm.gau(r + 1e-6, s, a);
			AtofTerm.gau(r - 1e-6, s, b);
			assertEquals((a[0] - b[0]) / 2e-6, o[1], 1e-7);
			assertEquals((a[1] - b[1]) / 2e-6, o[2], 1e-7);
		}
	}

	@Test
	public void boxConvolvedWithGaussian() {
		double ell = 1.0, sig = 0.1, dx = 0.001, sum = 0.0;
		double[] o = new double[3];
		for (double d = -6.0; d <= 6.0; d += dx) {
			AtofTerm.boxg(d, ell, sig, o);
			sum += o[0] * dx;
		}
		assertEquals(1.0, sum, 1e-6);
		AtofTerm.boxg(0.0, ell, 0.01, o);
		assertEquals(1.0 / ell, o[0], 1e-9);       // narrow resolution: the box itself
		AtofTerm.boxg(0.5, ell, sig, o);
		assertEquals(0.5 / ell, o[0], 1e-9);       // half height at the edge
		double[] a = new double[3], b = new double[3];
		for (double d : new double[] {0.0, 0.43, 0.5, 0.57, 1.2}) {
			AtofTerm.boxg(d, ell, sig, o);
			AtofTerm.boxg(-d, ell, sig, a);
			assertEquals("even in d", o[0], a[0], 1e-14);
			AtofTerm.boxg(d + 1e-6, ell, sig, a);
			AtofTerm.boxg(d - 1e-6, ell, sig, b);
			assertEquals("d at " + d, (a[0] - b[0]) / 2e-6, o[1], 1e-6 * Math.max(1.0, Math.abs(o[1])));
			assertEquals("d2 at " + d, (a[1] - b[1]) / 2e-6, o[2], 1e-5 * Math.max(1.0, Math.abs(o[2])));
		}
	}

	@Test
	public void wedgeTimePdf() {
		double[] p = timePar();
		AtofTerm.TrackState st = new AtofTerm.TrackState();
		double[] o = new double[3], g = new double[3];
		// the plain pdf is the mixture written out
		for (double r : new double[] {-1.0, 0.1, 0.4, 1.3}) {
			AtofTerm.tpdf(r, p, st, o);
			double[] n = new double[3];
			double[] c = {r - p[AtofTerm.P_TOFF], r - p[AtofTerm.P_TOFF], r - p[AtofTerm.P_TOFF] - p[AtofTerm.P_TML]};
			double[] s = {p[AtofTerm.P_TS1], p[AtofTerm.P_TS2], p[AtofTerm.P_TSL]};
			for (int i = 0; i < 3; i++) n[i] = Math.exp(-0.5 * (c[i] / s[i]) * (c[i] / s[i])) / Math.sqrt(2 * Math.PI) / s[i];
			double f2 = p[AtofTerm.P_TF2], fl = p[AtofTerm.P_TFL], fb = p[AtofTerm.P_TFB];
			double expect = (1.0 - fl - fb) * ((1 - f2) * n[0] + f2 * n[1]) + fl * n[2] + fb / (2.0 * p[AtofTerm.P_TWIN]);
			assertEquals(expect, o[0], 1e-14);
			double[] a = new double[3], b = new double[3];
			AtofTerm.tpdf(r + 1e-6, p, st, a);
			AtofTerm.tpdf(r - 1e-6, p, st, b);
			assertEquals((a[0] - b[0]) / 2e-6, o[1], 1e-6);
			assertEquals((a[1] - b[1]) / 2e-6, o[2], 1e-5);
		}
		// the taper switch selects the truncated pdf
		st.atofTaper = true;
		AtofTerm.tpdf(0.1, p, st, o);
		AtofTerm.tpdfHc(0.1, p, st, g);
		assertArrayEquals(g, o, 0.0);
	}

	@Test
	public void taperedWedgeTimePdf() {
		double[] p = timePar();
		AtofTerm.TrackState st = new AtofTerm.TrackState();
		double[] o = new double[3];
		double dx = 0.001, sum = 0.0;
		for (double r = -6.0; r <= 6.0; r += dx) {
			AtofTerm.tpdfHc(r, p, st, o);
			assertTrue(o[0] >= 1e-12);
			sum += o[0] * dx;
		}
		assertEquals("unit area inside the window", 1.0, sum, 0.02);
		AtofTerm.tpdfHc(p[AtofTerm.P_TOFF] + 3.0, p, st, o);
		assertEquals(1e-12, o[0], 1e-15);
		AtofTerm.tpdfHc(p[AtofTerm.P_TOFF] - 3.0, p, st, o);
		assertEquals(1e-12, o[0], 1e-15);
		// first and second derivatives are consistent through the taper region
		double[] a = new double[3], b = new double[3];
		for (double rOff : new double[] {-1.47, -1.0, -0.3, 0.2, 1.2, 1.43, 1.5, 1.53}) {
			double r = p[AtofTerm.P_TOFF] + rOff;
			AtofTerm.tpdfHc(r, p, st, o);
			AtofTerm.tpdfHc(r + 1e-6, p, st, a);
			AtofTerm.tpdfHc(r - 1e-6, p, st, b);
			assertEquals("d at " + rOff, (a[0] - b[0]) / 2e-6, o[1], 1e-5 * Math.max(1.0, Math.abs(o[1])));
			assertEquals("d2 at " + rOff, (a[1] - b[1]) / 2e-6, o[2], 1e-4 * Math.max(1.0, Math.abs(o[2])));
		}
		// the window override narrows the pdf
		st.tWinOverride = 1.0;
		AtofTerm.tpdfHc(p[AtofTerm.P_TOFF] + 1.2, p, st, o);
		assertEquals(1e-12, o[0], 1e-15);
	}

	@Test
	public void timeSinceStartHandlesTheStartSubtraction() {
		GFitEvent ev = new GFitEvent();
		ev.startTime = 2.0;
		assertEquals(3.0, AtofTerm.timeSinceStart(5.0, ev), 1e-15);
		ev.atofTimeHasStartSub = true;
		assertEquals(5.0, AtofTerm.timeSinceStart(5.0, ev), 1e-15);
		ev.startTime = Double.NaN;
		assertTrue(Double.isNaN(AtofTerm.timeSinceStart(5.0, ev)));
	}

	@Test
	public void eigenDecompositionOf4x4() {
		AtofTerm.TrackState st = new AtofTerm.TrackState();
		double[] lam = {-2.0, 0.5, 3.0, 7.0};
		double[] q = new double[16];
		for (int i = 0; i < 4; i++) q[i * 5] = 1.0;
		int[][] pq = {{0, 1}, {1, 2}, {2, 3}};
		double[] ang = {0.3, 0.5, 0.7};
		for (int r = 0; r < 3; r++) {
			double c = Math.cos(ang[r]), s = Math.sin(ang[r]);
			for (int k = 0; k < 4; k++) {
				double a = q[k * 4 + pq[r][0]], b = q[k * 4 + pq[r][1]];
				q[k * 4 + pq[r][0]] = c * a - s * b;
				q[k * 4 + pq[r][1]] = s * a + c * b;
			}
		}
		for (int i = 0; i < 4; i++)
			for (int j = 0; j < 4; j++) {
				double s = 0.0;
				for (int k = 0; k < 4; k++) s += q[i * 4 + k] * lam[k] * q[j * 4 + k];
				st.Cxx[i * 4 + j] = s;
			}
		AtofTerm.eigh4(st);
		double[] w = st.ew.clone();
		java.util.Arrays.sort(w);
		assertArrayEquals(lam, w, 1e-12);
		for (int i = 0; i < 4; i++)
			for (int j = 0; j < 4; j++) {
				double s = 0.0, o = 0.0;
				for (int k = 0; k < 4; k++) {
					s += st.ev[i * 4 + k] * st.ew[k] * st.ev[j * 4 + k];
					o += st.ev[k * 4 + i] * st.ev[k * 4 + j];
				}
				assertEquals(st.Cxx[i * 4 + j], s, 1e-12);
				assertEquals(i == j ? 1.0 : 0.0, o, 1e-12);
			}
	}

	// ---- layer likelihood

	/** bar layer parameters of a toy table: z core 3 mm with a 10 mm tail, azimuth row 0.1047 rad, hit probability 0.5. */
	private static AtofTerm.TrackState barState() {
		AtofTerm.TrackState st = new AtofTerm.TrackState();
		double[] p = new double[AtofTerm.NP];
		p[AtofTerm.P_BZS1] = 3.0; p[AtofTerm.P_BZS2] = 10.0; p[AtofTerm.P_BZF2] = 0.1; p[AtofTerm.P_BPSIG] = 0.01;
		p[AtofTerm.P_ROWW] = 0.1047; p[AtofTerm.P_ETAB] = 0.5; p[AtofTerm.P_RHOB] = 5.7e-4;
		st.par = p;
		st.ncand = 1;
		st.cz[0] = 10.0; st.cphi[0] = 0.5; st.ct[0] = 1.0; st.cbar[0] = 1;
		return st;
	}

	@Test
	public void layerLikelihoodBehaviour() {
		AtofTerm.TrackState st = barState();
		double[] x = {0.5, 10.0, 0.0, 1.0};
		double cMatch = AtofTerm.layerEval(0, x, st, false);
		assertTrue(cMatch < -5.0);
		assertTrue(st.info[0] > 0.99 && st.info[0] <= 1.0);
		assertEquals(0.0, st.info[1], 0.0);
		assertEquals(0.0, st.info[2], 1e-12);
		double[] far = {0.5, 80.0, 0.0, 1.0};
		double cFar = AtofTerm.layerEval(0, far, st, false);
		assertTrue(cFar > cMatch + 10.0);
		assertTrue(st.info[0] < 0.1);
		// layer not reached: zero cost and no candidate
		double[] none = {0.5, 10.0, 0.0, 0.0};
		assertEquals(0.0, AtofTerm.layerEval(0, none, st, true), 0.0);
		assertEquals(-1.0, st.info[1], 0.0);
		// no candidate at all: -2 log(1 - eta w)
		st.ncand = 0;
		assertEquals(-2.0 * Math.log(0.5), AtofTerm.layerEval(0, x, st, false), 1e-12);
		// a wedge candidate is ignored by the bar layer
		st.ncand = 1;
		st.cbar[0] = 0;
		assertEquals(-2.0 * Math.log(0.5), AtofTerm.layerEval(0, x, st, false), 1e-12);
	}

	@Test
	public void layerGradientAndHessianMatchFiniteDifferences() {
		AtofTerm.TrackState st = barState();
		double[] x = {0.448, 12.0, 0.0, 0.8};      // azimuth at the edge of the row, z off by 2 mm
		AtofTerm.layerEval(0, x, st, true);
		double[] cx = st.Cx.clone(), cxx = st.Cxx.clone();
		double h = 1e-6;
		for (int a = 0; a < 4; a++) {
			if (a == 2) continue;
			double[] xp = x.clone(), xm = x.clone();
			xp[a] += h;
			xm[a] -= h;
			double fd = (AtofTerm.layerEval(0, xp, st, false) - AtofTerm.layerEval(0, xm, st, false)) / (2 * h);
			assertEquals("gradient " + a, fd, cx[a], 1e-4 * Math.max(1.0, Math.abs(fd)));
			AtofTerm.layerEval(0, xp, st, true);
			double[] gp = st.Cx.clone();
			AtofTerm.layerEval(0, xm, st, true);
			double[] gm = st.Cx.clone();
			for (int b = 0; b < 4; b++)
				assertEquals("hessian " + b + "," + a, (gp[b] - gm[b]) / (2 * h), cxx[b * 4 + a], 1e-3 * Math.max(1.0, Math.abs(cxx[b * 4 + a])));
		}
	}

	// ---- candidates

	private static GFitEvent rows() {
		GFitEvent ev = new GFitEvent();
		ev.startTime = 2.0;
		double[] phi = {0.5, 1.0, -1.0, -0.5};
		int n = 4;
		ev.ax = new double[n]; ev.ay = new double[n]; ev.az = new double[] {10.0, 5.0, 3.0, 1.0};
		for (int i = 0; i < n; i++) { ev.ax[i] = 80.0 * Math.cos(phi[i]); ev.ay[i] = 80.0 * Math.sin(phi[i]); }
		ev.tBank = new double[] {5.0, 6.0, 7.0, 8.0};
		ev.tFinal = ev.tBank.clone();
		ev.isBar = new boolean[] {true, true, false, false};
		ev.sector = new int[] {3, 4, 7, 8};
		ev.layer = new int[] {1, 0, 0, 0};
		ev.comp = new int[] {10, 10, 0, 0};
		return ev;
	}

	@Test
	public void attachTakesRowsInThePhiWindow() {
		GFitEvent ev = rows();
		double[] par = new double[AtofTerm.NP];
		par[AtofTerm.P_TWIN] = 1.0;       // time association off: the weight is the time since start
		double[] rec = new double[AtofTerm.NI];
		rec[7] = 1.0; rec[0] = 0.5;       // bar reached at phi 0.5
		rec[15] = 1.0; rec[8] = -1.0;     // wedge reached at phi -1
		double[] off = new double[60], scale = new double[60];
		java.util.Arrays.fill(scale, 1.0);
		off[13] = 2.0; scale[13] = 2.0;
		AtofTerm.TrackState st = new AtofTerm.TrackState();
		AtofTerm.attachWithIntercepts(rec, 0.0, ev, par, off, scale, false, GFitConfig.stockDefault(), st);
		assertEquals(2, st.ncand);
		assertEquals(0, st.fnone);
		assertEquals(0, st.crow[0]);
		assertEquals(2, st.crow[1]);
		assertEquals(1, st.cbar[0]);
		assertEquals(0, st.cbar[1]);
		assertEquals(3, st.csec[0]);
		assertEquals(10, st.ccomp[0]);
		assertEquals((10.0 - 2.0) / 2.0, st.cz[0], 1e-12);      // bar z recalibration of bar 4 * 3 + 1
		assertEquals(3.0, st.cz[1], 0.0);                       // wedge: none
		assertEquals(0.5, st.cphi[0], 1e-12);
		assertEquals(-1.0, st.cphi[1], 1e-12);
		assertEquals(3.0, st.ct[0], 1e-12);                     // 5 - start 2
		assertEquals(5.0, st.ct[1], 1e-12);
		// no recalibration given: raw z
		AtofTerm.attachWithIntercepts(rec, 0.0, ev, par, null, null, false, GFitConfig.stockDefault(), st);
		assertEquals(10.0, st.cz[0], 0.0);
		// nothing near the intercepts: no candidates and the none flag
		rec[0] = 2.5; rec[8] = 2.5;
		AtofTerm.attachWithIntercepts(rec, 0.0, ev, par, off, scale, false, GFitConfig.stockDefault(), st);
		assertEquals(0, st.ncand);
		assertEquals(1, st.fnone);
	}

	@Test
	public void barFilterKeepsEarliestPerSector() {
		GFitEvent ev = new GFitEvent();
		ev.startTime = 0.0;
		ev.atofTimeHasStartSub = true;
		int n = 8;
		ev.isBar = new boolean[] {true, true, true, true, true, true, true, false};
		ev.sector = new int[] {2, 2, 2, 5, 7, 6, 8, 2};
		ev.layer = new int[] {0, 1, 2, 0, 0, 0, 3, 0};
		ev.comp = new int[n];
		ev.ax = new double[n]; ev.ay = new double[n];
		ev.az = new double[] {0.0, 0.0, 0.0, 0.0, 0.0, 250.0, 0.0, 0.0};
		ev.tBank = new double[] {1.0, 2.0, 5.0, 1.0, 20.0, 1.0, 1.0, 1.0};
		ev.tFinal = ev.tBank;
		ev.aEnergy = new double[] {2.0, 2.0, 2.0, 2.0, 2.0, 2.0, 2.0, 2.0};
		GFitConfig cfg = GFitConfig.highRateDefault().withBarCrosstalkVeto(false);
		// rows: 0 earliest of sector 2; 1 within 3 ns of it; 2 later by 4 ns; 3 alone; 4 too late; 5 beyond the z cut; 7 wedge
		boolean[] keep = AtofTerm.filterBarCandidates(ev, cfg);
		assertArrayEquals(new boolean[] {true, false, true, true, false, false, true, false}, keep);
		// a non-positive energy removes the row
		ev.aEnergy[3] = 0.0;
		assertTrue(!AtofTerm.filterBarCandidates(ev, cfg)[3]);
		ev.aEnergy[3] = 2.0;
		// neighbouring bars b = 4 sector + layer: row 6 is bar 35 at 1.0 ns; a bar 36 at 1.5 ns follows it and is vetoed
		ev.sector[4] = 9; ev.layer[4] = 0; ev.tBank[4] = 1.5;
		keep = AtofTerm.filterBarCandidates(ev, cfg);
		assertTrue(keep[4]);
		keep = AtofTerm.filterBarCandidates(ev, cfg.withBarCrosstalkVeto(true));
		assertTrue(!keep[4]);
		assertTrue(keep[6]);
	}

	/** per-sector time filter: a bar row within 3 ns after an earlier one of its sector, outside |z| &lt;= 199.85 mm or without energy is no candidate. */
	@Test
	public void barTimeFilterDropsCloseOutOfAcceptanceAndEnergylessRows() {
		GFitEvent ev = new GFitEvent();
		ev.startTime = 50.0;
		ev.atofTimeHasStartSub = true;
		// r0 sector 2 at 1.0 ns kept, r1 sector 2 at 2.5 ns (within 3 ns of r0) dropped, r2 sector 2 at 4.5 ns kept,
		// r3 sector 4 at z = 210 mm dropped, r4 sector 5 with zero energy dropped
		ev.isBar = new boolean[] {true, true, true, true, true};
		ev.sector = new int[] {2, 2, 2, 4, 5};
		ev.layer = new int[] {0, 1, 2, 0, 0};
		ev.comp = new int[] {10, 10, 10, 10, 10};
		ev.ax = new double[5]; ev.ay = new double[5];
		ev.az = new double[] {10.0, 12.0, 14.0, 210.0, 10.0};
		ev.tBank = new double[] {1.0, 2.5, 4.5, 2.0, 2.0};
		ev.tFinal = ev.tBank;
		ev.aEnergy = new double[] {2.5, 2.0, 2.0, 2.0, 0.0};
		boolean[] keep = AtofTerm.filterBarCandidates(ev, GFitConfig.highRateDefault());
		assertArrayEquals(new boolean[] {true, false, true, false, false}, keep);
		assertEquals(5, ev.nAtof());      // the filter only flags candidates, the event rows stay
	}

	/** crosstalk veto: a bar hit up to 1.5 ns after a hit of an adjacent bar (index 4 sector + layer, modulo 60) is dropped. */
	@Test
	public void crosstalkVetoDropsBarAfterAdjacentBar() {
		GFitEvent ev = new GFitEvent();
		ev.startTime = 50.0;
		ev.atofTimeHasStartSub = true;
		// bars 59 and 0 are adjacent modulo 60: r1 at 1.8 ns follows r0 at 1.0 ns and is vetoed; bars 4 and 8 are isolated
		ev.isBar = new boolean[] {true, true, true, true};
		ev.sector = new int[] {14, 0, 1, 2};
		ev.layer = new int[] {3, 0, 0, 0};
		ev.comp = new int[] {10, 10, 10, 10};
		ev.ax = new double[4]; ev.ay = new double[4];
		ev.az = new double[] {10.0, 10.0, 10.0, 10.0};
		ev.tBank = new double[] {1.0, 1.8, 3.0, 1.0};
		ev.tFinal = ev.tBank;
		ev.aEnergy = new double[] {2.0, 2.0, 2.0, 2.0};
		assertArrayEquals(new boolean[] {true, false, true, true}, AtofTerm.filterBarCandidates(ev, GFitConfig.highRateDefault()));
		assertArrayEquals(new boolean[] {true, true, true, true},
			AtofTerm.filterBarCandidates(ev, GFitConfig.highRateDefault().withBarCrosstalkVeto(false)));
	}

	// ---- table

	@Test
	public void tableFromKeys() {
		java.util.function.ToDoubleFunction<String> f = k -> 1.0 + (Math.abs(k.hashCode()) % 97);
		double[] bz = new double[240];
		for (int b = 0; b < 60; b++) { bz[2 * b] = 0.1 * b; bz[120 + 2 * b] = 1.0 + 0.01 * b; }
		AtofPositionTable t = AtofPositionTable.fromKeys(f, bz);
		double[] p = t.par();
		for (int i = 0; i < SPATIAL.length; i++) if (!SPATIAL[i].equals("bz_off")) assertEquals(SPATIAL[i], f.applyAsDouble(SPATIAL[i]), p[i], 0.0);
		assertEquals(f.applyAsDouble("bz_off_wW"), p[AtofTerm.P_BZOFF], 0.0);
		assertEquals(f.applyAsDouble("t_win"), p[AtofTerm.P_TWIN], 0.0);
		for (int j = 0; j < TIME.length; j++) assertEquals(f.applyAsDouble("t_deployed_entry_" + TIME[j]), p[AtofTerm.P_TOFF + j], 0.0);
		assertEquals(1.0, p[AtofTerm.P_BARON], 0.0);
		assertEquals(1.0, p[AtofTerm.P_FORCEW], 0.0);
		assertEquals(0.0, t.withForceW(false).par()[AtofTerm.P_FORCEW], 0.0);
		assertEquals(1.0, p[AtofTerm.P_FORCEW], 0.0);        // the original is unchanged
		for (int b = 0; b < 60; b++) {
			assertEquals(0.1 * b, t.recalOffset()[b], 0.0);
			assertEquals(1.0 + 0.01 * b, t.recalScale()[b], 0.0);
		}
		try {
			new AtofPositionTable(new double[3], new double[60], new double[60]);
			fail("wrong parameter count accepted");
		} catch (IllegalArgumentException e) {
			// expected
		}
	}
}
