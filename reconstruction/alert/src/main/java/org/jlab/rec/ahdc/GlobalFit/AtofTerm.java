package org.jlab.rec.ahdc.GlobalFit;

import java.util.Arrays;

/**
 * ATOF position term of the global fit: per-track candidate attach from the event's ATOF rows and the track seed, the
 * frozen wedge association weight, the likelihood pieces (box convolved with a Gaussian, Gaussian, wrapped residual,
 * wedge time pdf, per-layer evaluation) and the cost with its gradient and both Hessians chained
 * through the finite-difference intercept Jacobian. The parameter vector is the 33 slots P_*
 * (see {@link AtofPositionTable}). All per-track state lives in {@link TrackState}; nothing is
 * allocated by termCost.
 */
public final class AtofTerm {

	/** intercept record length. */
	static final int NI = Propagator.NI;
	/** ATOF row pitch in phi [rad] and candidate windows in rows. */
	static final double ROW = Math.toRadians(6.0), WIN_ROWS = 3.0, NONE_ROWS = 1.5;
	private static final double SQ2 = Math.sqrt(2.0), ISQ2PI = 1.0 / Math.sqrt(2.0 * Math.PI), TWOPI = 2.0 * Math.PI;
	private static final double TAPER_LO_OFFSET = 0.10, TAPER_HI_OFFSET = 0.05, TPDF_FLOOR = 1e-12;
	/** bar time filter: bar rows with |z| up to BAR_FILTER_ZMAX_MM and a time since start in [-BAR_FILTER_T_EARLY_NS, BAR_FILTER_T_LATE_NS] are
	 * kept per sector at most one per BAR_FILTER_DT_NS window. */
	private static final double BAR_FILTER_ZMAX_MM = 199.85, BAR_FILTER_T_EARLY_NS = 2.0, BAR_FILTER_T_LATE_NS = 14.9, BAR_FILTER_DT_NS = 3.0;
	/** crosstalk veto: a bar hit is dropped when an adjacent bar fired up to this long before it [ns]. */
	private static final double CROSSTALK_WINDOW_NS = 1.5;
	private static final int NPAR = GFitWorkspace.NPAR;
	private static final int NC = GFitWorkspace.NC;

	/** indices of the parameter vector. */
	public static final int P_WZLEN = 0, P_WZSIG = 1, P_WZOFF = 2, P_ROWW = 3, P_WPSIG = 4, P_WPOFF = 5, P_BZOFF = 6, P_BZS1 = 7,
		P_BZS2 = 8, P_BZF2 = 9, P_BPSIG = 10, P_BPOFF = 11, P_ETAW = 12, P_ETAB = 13, P_RHOW = 14, P_RHOB = 15, P_TOFF = 16,
		P_TS1 = 17, P_TS2 = 18, P_TF2 = 19, P_TML = 20, P_TSL = 21, P_TFL = 22, P_TFB = 23, P_TWIN = 24, P_TON = 25, P_TMODE = 26,
		P_BARON = 27, P_FORCEW = 28, P_ZMID = 29, P_TASSOC = 30, P_TRA = 31, P_TRB = 32;
	public static final int NP = 33;

	private AtofTerm() {}

	/** Per-track ATOF state: candidates, parameter vector, seed record and the fixed scratch of termCost. One per thread. */
	public static final class TrackState {
		/** candidates: z [mm], row-centre phi [rad], frozen weight (or time - start), bar flag, sector, component, row in event. */
		public double[] cz = new double[64], cphi = new double[64], ct = new double[64];
		public int[] cbar = new int[64], csec = new int[64], ccomp = new int[64], crow = new int[64];
		public int ncand;
		/** ATOF_NONE flag (no candidate near the seed intercept). */
		public int fnone;
		/** parameter vector (reference, not copied). */
		public double[] par;
		/** intercept record of the seed (atof_seed). */
		public final double[] record = new double[NI];
		/** tapered wedge time pdf switch and optional t_win override (<= 0 uses par[P_TWIN]). */
		public boolean atofTaper;
		public double tWinOverride;

		// scratch of the layer evaluation and the cost
		final double[] x = new double[4], Cx = new double[4], Cxx = new double[16], info = new double[4];
		final double[] J = new double[4 * NPAR], Cc = new double[16];
		final double[] Sx = new double[3], Sxx = new double[9];
		final double[] gz3 = new double[3], gp3 = new double[3], g1 = new double[3], g2 = new double[3], g3 = new double[3];
		final double[] tp3 = new double[3];
		final double[] ea = new double[16], ev = new double[16], ew = new double[4];

		void grow(int n) {
			if (n <= cz.length) return;
			int m = Math.max(n, 2 * cz.length);
			cz = Arrays.copyOf(cz, m); cphi = Arrays.copyOf(cphi, m); ct = Arrays.copyOf(ct, m);
			cbar = Arrays.copyOf(cbar, m); csec = Arrays.copyOf(csec, m);
			ccomp = Arrays.copyOf(ccomp, m); crow = Arrays.copyOf(crow, m);
		}
	}

	// ================================================================== likelihood pieces

	/** box(ell) convolved with N(0, sig) at d: value and first, second derivative in d. */
	static void boxg(double d, double ell, double sig, double[] o) {
		double a = (d + 0.5 * ell) / sig, b = (d - 0.5 * ell) / sig;
		o[0] = (0.5 * GFitMath.erfc(-a / SQ2) - 0.5 * GFitMath.erfc(-b / SQ2)) / ell;
		double pa = Math.exp(-0.5 * a * a) * ISQ2PI, pb = Math.exp(-0.5 * b * b) * ISQ2PI;
		o[1] = (pa - pb) / (sig * ell);
		o[2] = (-a * pa + b * pb) / (sig * sig * ell);
	}

	/** Gaussian and its derivatives in r. */
	static void gau(double r, double s, double[] o) {
		double q = r / s;
		double n = Math.exp(-0.5 * (q * q)) * ISQ2PI / s;
		o[0] = n;
		o[1] = -r / (s * s) * n;
		o[2] = (r * r / Math.pow(s, 4) - 1.0 / (s * s)) * n;
	}

	static double wrap(double x) { return x - TWOPI * Math.floor((x + Math.PI) / TWOPI); }

	/** wedge time pdf at the residual r and its first and second derivative (the tapered form when st.atofTaper is enabled); scratch g1, g2, g3 of st. */
	static void tpdf(double r, double[] par, TrackState st, double[] o) {
		if (st.atofTaper) {
			tpdfHc(r, par, st, o);
			return;
		}
		gau(r - par[P_TOFF], par[P_TS1], st.g1);
		gau(r - par[P_TOFF], par[P_TS2], st.g2);
		gau(r - par[P_TOFF] - par[P_TML], par[P_TSL], st.g3);
		double f2 = par[P_TF2], fl = par[P_TFL], fb = par[P_TFB];
		double c = 1.0 - fl - fb;
		o[0] = c * ((1 - f2) * st.g1[0] + f2 * st.g2[0]) + fl * st.g3[0] + fb / (2.0 * par[P_TWIN]);
		o[1] = c * ((1 - f2) * st.g1[1] + f2 * st.g2[1]) + fl * st.g3[1];
		o[2] = c * ((1 - f2) * st.g1[2] + f2 * st.g2[2]) + fl * st.g3[2];
	}

	/** truncated wedge time PDF inside |r - toff| <= t_win with C^2 quintic taper outside and 1e-12 floor. */
	public static void tpdfHc(double r, double[] par, TrackState st, double[] o) {
		double tWin = st.tWinOverride > 0.0 ? st.tWinOverride : (par[P_TWIN] > 0.0 ? par[P_TWIN] : 1.5);
		double rOff = r - par[P_TOFF];
		double s1 = par[P_TS1], s2 = par[P_TS2], f2 = par[P_TF2];
		double ml = par[P_TML], sl = par[P_TSL], fl = par[P_TFL], fb = par[P_TFB];

		gau(rOff, s1, st.g1);
		gau(rOff, s2, st.g2);
		gau(rOff - ml, sl, st.g3);
		double icore = (1.0 - f2) * (1.0 - GFitMath.erfc(tWin / (SQ2 * s1))) + f2 * (1.0 - GFitMath.erfc(tWin / (SQ2 * s2)));
		double ilate = 0.5 * (GFitMath.erfc((-tWin - ml) / (SQ2 * sl)) - GFitMath.erfc((tWin - ml) / (SQ2 * sl)));

		double c = Math.max(0.0, 1.0 - fl - fb);
		double sigMix = c * ((1.0 - f2) * st.g1[0] + f2 * st.g2[0]) + fl * st.g3[0];
		double sigMix1 = c * ((1.0 - f2) * st.g1[1] + f2 * st.g2[1]) + fl * st.g3[1];
		double sigMix2 = c * ((1.0 - f2) * st.g1[2] + f2 * st.g2[2]) + fl * st.g3[2];
		double zMix = Math.max(c * icore + fl * ilate, 1e-6);
		double invZ = (1.0 - fb) / zMix;
		double ps = sigMix * invZ, ps1 = sigMix1 * invZ, ps2 = sigMix2 * invZ;
		double pRaw = ps + fb / (2.0 * tWin);

		double tLo = Math.max(0.0, tWin - TAPER_LO_OFFSET);
		double tHi = tWin + TAPER_HI_OFFSET;
		double ar = Math.abs(rOff);
		double w, dw, d2w;
		if (ar <= tLo) {
			w = 1.0; dw = 0.0; d2w = 0.0;
		} else if (ar >= tHi) {
			w = 0.0; dw = 0.0; d2w = 0.0;
		} else {
			double invSp = 1.0 / (tHi - tLo);
			double u = (ar - tLo) * invSp;
			double om = 1.0 - u, u2 = u * u;
			w = 1.0 - u2 * u * (10.0 - 15.0 * u + 6.0 * u2);
			double dwDu = -30.0 * u2 * om * om;
			double d2wDu2 = -60.0 * u * om * (1.0 - 2.0 * u);
			double sgn = rOff >= 0.0 ? 1.0 : -1.0;
			dw = sgn * dwDu * invSp;
			d2w = d2wDu2 * invSp * invSp;
		}
		o[0] = w * pRaw + TPDF_FLOOR;
		o[1] = dw * pRaw + w * ps1;
		o[2] = d2w * pRaw + 2.0 * dw * ps1 + w * ps2;
	}

	/**
	 * Cost C = -2 log LR of one layer (L 0 bar, 1 wedge) at the intercept x = (phi, z, t, w); with want the gradient st.Cx (4)
	 * and exact Hessian st.Cxx (4 x 4 flat) in x. st.info: posterior hit probability, index of the most probable candidate
	 * (-1 none), its residuals dz, dphi. x[3] &lt;= 0: layer not reached, C = 0.
	 */
	static double layerEval(int L, double[] x, TrackState st, boolean want) {
		final double[] par = st.par, info = st.info, Cx = st.Cx, Cxx = st.Cxx;
		for (int i = 0; i < 4; i++) info[i] = 0.0;
		info[1] = -1.0;
		if (want) {
			for (int i = 0; i < 4; i++) Cx[i] = 0.0;
			for (int i = 0; i < 16; i++) Cxx[i] = 0.0;
		}
		double w = x[3];
		if (!(w > 0.0)) return 0.0;
		boolean bar = L == 0;
		double eta = bar ? par[P_ETAB] : par[P_ETAW];
		double rho = bar ? par[P_RHOB] : par[P_RHOW];
		double S = 0.0;
		final double[] Sx = st.Sx, Sxx = st.Sxx;
		for (int i = 0; i < 3; i++) Sx[i] = 0.0;
		for (int i = 0; i < 9; i++) Sxx[i] = 0.0;
		double best = -1.0;
		final double[] fz = st.gz3, fp = st.gp3;
		for (int c = 0; c < st.ncand; c++) {
			if (st.cbar[c] >= 2 || (st.cbar[c] == 1) != bar) continue;
			double dz, dp;
			if (bar) {
				dz = st.cz[c] - x[1] - par[P_BZOFF];
				gau(dz, par[P_BZS1], st.g1);
				gau(dz, par[P_BZS2], st.g2);
				double f2 = par[P_BZF2];
				fz[0] = (1 - f2) * st.g1[0] + f2 * st.g2[0];
				fz[1] = (1 - f2) * st.g1[1] + f2 * st.g2[1];
				fz[2] = (1 - f2) * st.g1[2] + f2 * st.g2[2];
				dp = wrap(st.cphi[c] - x[0] - par[P_BPOFF]);
				boxg(dp, par[P_ROWW], par[P_BPSIG], fp);
			} else {
				dz = st.cz[c] - x[1] - par[P_WZOFF];
				boxg(dz, par[P_WZLEN], par[P_WZSIG], fz);
				dp = wrap(st.cphi[c] - x[0] - par[P_WPOFF]);
				boxg(dp, par[P_ROWW], par[P_WPSIG], fp);
			}
			double ft = 1.0, ft1 = 0.0, ft2 = 0.0;      // the time weight is frozen: its x-derivatives are 0 (kept as terms so a non-finite fz, fp still gives NaN)
			if (!bar && par[P_TASSOC] > 0.5 && Double.isFinite(st.ct[c])) ft = st.ct[c];
			double gz = -fz[1], gp = -fp[1], gt = -ft1;
			double Lc = fz[0] * fp[0] * ft;
			S += Lc;
			if (Lc > best) {
				best = Lc; info[1] = c; info[2] = dz; info[3] = dp;
			}
			if (want) {
				Sx[0] += gp * fz[0] * ft; Sx[1] += gz * fp[0] * ft; Sx[2] += fz[0] * fp[0] * gt;
				Sxx[0] += fp[2] * fz[0] * ft; Sxx[4] += fz[2] * fp[0] * ft; Sxx[8] += fz[0] * fp[0] * ft2;
				Sxx[1] += gp * gz * ft; Sxx[2] += gp * fz[0] * gt; Sxx[5] += fp[0] * gz * gt;
			}
		}
		S /= rho;
		double LR = (1.0 - eta * w) + eta * w * S;
		if (1e-300 > LR) LR = 1e-300;
		info[0] = eta * w * S / LR;
		if (want) {
			for (int i = 0; i < 3; i++) Sx[i] /= rho;
			for (int i = 0; i < 9; i++) Sxx[i] /= rho;
			Sxx[3] = Sxx[1]; Sxx[6] = Sxx[2]; Sxx[7] = Sxx[5];
			double[] LRx = st.ea, LRxx = st.ev;  // 4 and 16 of the eigen scratch, free here
			for (int i = 0; i < 16; i++) LRxx[i] = 0.0;
			for (int a = 0; a < 3; a++) {
				LRx[a] = eta * w * Sx[a];
				LRxx[a * 4 + 3] = eta * Sx[a];
				LRxx[3 * 4 + a] = eta * Sx[a];
				for (int b = 0; b < 3; b++) LRxx[a * 4 + b] = eta * w * Sxx[a * 3 + b];
			}
			LRx[3] = eta * (S - 1.0);
			for (int a = 0; a < 4; a++) {
				Cx[a] = -2.0 * LRx[a] / LR;
				for (int b = 0; b < 4; b++) Cxx[a * 4 + b] = -2.0 * LRxx[a * 4 + b] / LR + 2.0 * LRx[a] * LRx[b] / (LR * LR);
			}
		}
		return -2.0 * Math.log(LR);
	}

	/** eigen decomposition of the symmetric 4 x 4 matrix st.Cxx by cyclic Jacobi rotations: eigenvalues st.ew, vectors in the columns of st.ev. */
	static void eigh4(TrackState st) {
		final double[] a = st.ea, v = st.ev, w = st.ew;
		System.arraycopy(st.Cxx, 0, a, 0, 16);
		for (int i = 0; i < 16; i++) v[i] = 0.0;
		for (int i = 0; i < 4; i++) v[i * 5] = 1.0;
		double fro = 0.0;
		for (int i = 0; i < 16; i++) fro += a[i] * a[i];
		for (int sweep = 0; sweep < 60; sweep++) {
			double off = 0.0;
			for (int p = 0; p < 3; p++) for (int q = p + 1; q < 4; q++) off += 2.0 * a[p * 4 + q] * a[p * 4 + q];
			if (!(off > 1e-34 * fro)) break;
			for (int p = 0; p < 3; p++) {
				for (int q = p + 1; q < 4; q++) {
					double apq = a[p * 4 + q];
					if (apq == 0.0) continue;
					double theta = (a[q * 4 + q] - a[p * 4 + p]) / (2.0 * apq);
					double t = (theta >= 0 ? 1.0 : -1.0) / (Math.abs(theta) + Math.sqrt(theta * theta + 1.0));
					double c = 1.0 / Math.sqrt(t * t + 1.0), s = t * c;
					for (int k = 0; k < 4; k++) {  // A <- A J
						double akp = a[k * 4 + p], akq = a[k * 4 + q];
						a[k * 4 + p] = c * akp - s * akq;
						a[k * 4 + q] = s * akp + c * akq;
					}
					for (int k = 0; k < 4; k++) {  // A <- J^T A
						double apk = a[p * 4 + k], aqk = a[q * 4 + k];
						a[p * 4 + k] = c * apk - s * aqk;
						a[q * 4 + k] = s * apk + c * aqk;
					}
					for (int k = 0; k < 4; k++) {  // V <- V J
						double vkp = v[k * 4 + p], vkq = v[k * 4 + q];
						v[k * 4 + p] = c * vkp - s * vkq;
						v[k * 4 + q] = s * vkp + c * vkq;
					}
				}
			}
		}
		for (int i = 0; i < 4; i++) w[i] = a[i * 5];
	}

	/**
	 * ATOF cost at u from the intercept array ia (16 rows x 20: row 0 nominal, row 1 + j the propagation at u + step_j e_j).
	 * With want adds the gradient to g and the Gauss-Newton (PSD-clipped I-space Hessian) and exact I-space Hessians to hc,
	 * he (upper triangle j &lt;= m, flat [j * 15 + m]); the caller symmetrises.
	 */
	public static double termCost(double[] u, double[] ia, boolean want, int npar, double ze, TrackState st, double[] g,
			double[] hc, double[] he) {
		final double[] par = st.par, x = st.x, Cx = st.Cx, Cxx = st.Cxx, J = st.J, Cc = st.Cc;
		double fv = 0.0;
		for (int L = 0; L < 2; L++) {
			if (L == 0 && par[P_BARON] < 0.5) continue;
			int b = 8 * L;
			boolean zmid = par[P_ZMID] > 0.5;
			int ip = zmid ? 16 + 2 * L : b;
			int iz = zmid ? ip + 1 : b + 1;
			boolean tmode = par[P_TMODE] > 0.5;
			x[0] = ia[ip]; x[1] = ia[iz]; x[3] = ia[b + 5];
			x[2] = par[P_TRA] + par[P_TRB] * (tmode ? ia[b + 3] : ia[b + 2]);
			if (par[P_FORCEW] > 0.5) x[3] = (((int) ia[b + 7]) & 1) != 0 ? 1.0 : 0.0;
			fv += layerEval(L, x, st, want);
			if (want && x[3] > 0.0) {
				int fl0 = ((int) ia[b + 7]) & 1;
				int ti = tmode ? b + 3 : b + 2;
				for (int j = 0; j < npar; j++) {
					int r = (1 + j) * NI;
					if ((((int) ia[r + b + 7]) & 1) != fl0) {
						for (int a = 0; a < 4; a++) J[a * NPAR + j] = 0.0;
						continue;
					}
					double hj = j < 5 ? GFitConfig.stepU(j) : 1e-5;
					J[j] = wrap(ia[r + ip] - ia[ip]) / hj;
					J[NPAR + j] = (ia[r + iz] - ia[iz]) / hj;
					J[2 * NPAR + j] = par[P_TRB] * (ia[r + ti] - ia[ti]) / hj;
					J[3 * NPAR + j] = par[P_FORCEW] > 0.5 ? 0.0 : (ia[r + b + 5] - ia[b + 5]) / hj;
				}
				eigh4(st);
				for (int i = 0; i < 16; i++) Cc[i] = 0.0;
				for (int q = 0; q < 4; q++) {
					double e = st.ew[q];
					if (e > 0.0) {
						for (int a = 0; a < 4; a++) for (int c = 0; c < 4; c++) Cc[a * 4 + c] += e * st.ev[a * 4 + q] * st.ev[c * 4 + q];
					}
				}
				for (int j = 0; j < npar; j++) {
					for (int a = 0; a < 4; a++) g[j] += Cx[a] * J[a * NPAR + j];
					for (int m = j; m < npar; m++) {
						for (int a = 0; a < 4; a++) {
							for (int c = 0; c < 4; c++) {
								hc[j * NPAR + m] += J[a * NPAR + j] * Cc[a * 4 + c] * J[c * NPAR + m];
								he[j * NPAR + m] += J[a * NPAR + j] * Cxx[a * 4 + c] * J[c * NPAR + m];
							}
						}
					}
				}
			}
		}
		return fv;
	}

	// ================================================================== association at the fitted state

	/**
	 * Per-layer association at the fitted state u: propagates u with its kinks u[5..14], takes
	 * the intercept record into rec (length at least 20) and evaluates each layer (0 bar, 1 wedge) against the
	 * candidates of st (filled by {@link #attach}). out[2 L] = posterior hit probability of layer L, out[2 L + 1] = index in st
	 * of its most probable candidate (-1 none).
	 */
	public static void associate(double[] u, Propagator prop, GFitWorkspace ws, TrackState st, double[] rec, double[] out) {
		final boolean save = ws.saveSnapshots;
		ws.saveSnapshots = false;
		int nn = prop.run(u, ws);
		ws.saveSnapshots = save;
		for (int q = 0; q < NI; q++) rec[q] = 0.0;
		Propagator.atofIntercepts(ws.out, nn, ws.regnode, ws.aux, prop.stack().rOut, rec, 0);
		final double[] par = st.par, x = st.x;
		for (int L = 0; L < 2; L++) {
			int o = 8 * L;
			boolean zmid = par[P_ZMID] > 0.5;
			x[0] = zmid ? rec[16 + 2 * L] : rec[o];
			x[1] = zmid ? rec[17 + 2 * L] : rec[o + 1];
			x[3] = par[P_FORCEW] > 0.5 ? ((((int) rec[o + 7]) & 1) != 0 ? 1.0 : 0.0) : rec[o + 5];
			x[2] = par[P_TRA] + par[P_TRB] * (par[P_TMODE] > 0.5 ? rec[o + 3] : rec[o + 2]);
			layerEval(L, x, st, false);
			out[2 * L] = st.info[0];
			out[2 * L + 1] = st.info[1];
		}
	}

	// ================================================================== attach

	/** floor-mod: the result has the sign of the divisor (non-negative for a positive divisor), unlike Java's {@code %}. */
	private static double floorMod(double a, double b) {
		double m = a % b;
		if (m != 0.0 && m < 0.0) m += b;
		return m;
	}

	/**
	 * Candidate attach of one track: propagates the seed
	 * (st.record = intercept record), takes every ATOF row of the event within the phi window of the seed intercept (the last
	 * node's phi for a layer the seed does not reach), the ATOF_NONE flag, the bar z recalibration z_cal = (z - offset) /
	 * scale (recalOffset/recalScale: 60 values, null = none) and, when par[P_TASSOC] is on, the frozen
	 * wedge weight 2 t_win pdf_t(t_c - t_pred(seed) - off) (1 for bar rows, an unreached seed layer or a non-finite time);
	 * otherwise ct is the time - start. bankTimes selects the bank times instead of the final ones; a NaN start time gives a NaN ct.
	 */
	public static void attach(GFitTrack t, GFitEvent ev, double[] par, double[] recalOffset, double[] recalScale,
			boolean bankTimes, Propagator prop, GFitWorkspace ws, TrackState st) {
		attach(t, ev, par, recalOffset, recalScale, bankTimes, prop, GFitConfig.stockDefault(), ws, st);
	}

	/** Candidate attach with explicit configuration (taper, t_win override, bar filter, wedge phi window). */
	public static void attach(GFitTrack t, GFitEvent ev, double[] par, double[] recalOffset, double[] recalScale,
			boolean bankTimes, Propagator prop, GFitConfig cfg, GFitWorkspace ws, TrackState st) {
		final double[] rec = st.record;
		for (int q = 0; q < NI; q++) rec[q] = 0.0;
		double pl = 0.0;
		double p = t.seedP;  // seed momentum (proton)
		if (p > 0.03 && Double.isFinite(t.seedPhi) && Double.isFinite(t.seedTheta) && Double.isFinite(t.seedZ)) {
			int nn = prop.runSeed(t.seedPhi, p, t.seedTheta, t.seedZ, ws);
			Propagator.atofIntercepts(ws.out, nn, ws.regnode, ws.aux, prop.stack().rOut, rec, 0);
			pl = Math.atan2(ws.out[(nn - 1) * NC + 2], ws.out[(nn - 1) * NC + 1]);
		}
		attachWithIntercepts(rec, pl, ev, par, recalOffset, recalScale, bankTimes, cfg, st);
	}

	/** Re-attaches ATOF candidates around a given intercept record (seed or refitted state), never mutating ev.nAtof(). */
	static void attachWithIntercepts(double[] rec, double pl, GFitEvent ev, double[] par, double[] recalOffset, double[] recalScale,
			boolean bankTimes, GFitConfig cfg, TrackState st) {
		st.par = par;
		if (st.record != rec) System.arraycopy(rec, 0, st.record, 0, NI);
		boolean taper = cfg != null && cfg.atofTaper();
		double tWinCfg = cfg != null ? cfg.tWinOverride() : 0.0;
		st.atofTaper = taper;
		st.tWinOverride = tWinCfg;
		final int na = ev.nAtof();
		final double[] times = bankTimes ? ev.tBank : ev.tFinal;
		final double bwin = WIN_ROWS * ROW;
		final double wwin = (cfg != null ? cfg.wedgeWinRows() : WIN_ROWS) * ROW;
		final double tWinEff = tWinCfg > 0.0 ? tWinCfg : par[P_TWIN];
		final double c0bar = (((int) rec[7]) & 1) != 0 ? rec[0] : pl;
		final double c0wed = (((int) rec[15]) & 1) != 0 ? rec[8] : pl;
		final boolean tassoc = par[P_TASSOC] > 0.5;
		final boolean reached = (((int) rec[15]) & 1) != 0;
		final double tp = par[P_TMODE] > 0.5 ? rec[11] : rec[10];
		final boolean[] keepBar = cfg != null && cfg.barTimeFilter() ? filterBarCandidates(ev, cfg) : null;
		int none = 1, n = 0;
		for (int r = 0; r < na; r++) {
			boolean bar = ev.isBar[r];
			if (bar && keepBar != null && !keepBar[r]) continue;
			double ph = Math.atan2(ev.ay[r], ev.ax[r]) + 0.0;      // + 0.0 turns -0.0 into +0.0
			ph = floorMod(ph + Math.PI, TWOPI) - Math.PI;
			double cen = bar ? c0bar : c0wed;
			double dph = Math.abs(floorMod(ph - cen + Math.PI, TWOPI) - Math.PI);
			if (dph <= NONE_ROWS * ROW + 1e-9) none = 0;
			if (!(dph <= (bar ? bwin : wwin) + 1e-9)) continue;
			double time = timeSinceStart(times[r], ev);
			st.grow(n + 1);
			double zz = ev.az[r] + 0.0;      // + 0.0 turns -0.0 into +0.0
			if (recalOffset != null && bar) {
				int bi = Math.min(Math.max(4 * ev.sector[r] + ev.layer[r], 0), 59);
				zz = (zz - recalOffset[bi]) / recalScale[bi];
			}
			double w = time;
			if (tassoc) {
				if (bar) w = 1.0;
				else if (reached) {
					w = Double.isFinite(time) ? pdfTime(time - tp, par, st) * 2.0 * tWinEff : 1.0;
				} else w = 1.0;
			}
			st.cz[n] = zz; st.cphi[n] = ph; st.ct[n] = w; st.cbar[n] = bar ? 1 : 0;
			st.csec[n] = ev.sector[r]; st.ccomp[n] = ev.comp[r]; st.crow[n] = r;
			n++;
		}
		st.ncand = n;
		st.fnone = none;
	}

	/** Candidate-only per-sector bar filter that keeps the earliest bar hit within each 3 ns window (bars inside the z and time acceptance only); never mutates ev.nAtof(). */
	public static boolean[] filterBarCandidates(GFitEvent ev, GFitConfig cfg) {
		int na = ev.nAtof();
		boolean[] keep = new boolean[na];
		int[] bars = new int[na];
		double[] dt = new double[na];
		int nb = 0;
		boolean validStart = Double.isFinite(ev.startTime);
		for (int r = 0; r < na; r++) {
			if (!ev.isBar[r]) continue;
			if (!Double.isFinite(ev.az[r]) || Math.abs(ev.az[r]) > BAR_FILTER_ZMAX_MM) continue;
			if (ev.aEnergy != null && (!Double.isFinite(ev.aEnergy[r]) || ev.aEnergy[r] <= 0.0)) continue;
			if (!validStart) {
				keep[r] = true;
				continue;
			}
			double t = timeSinceStart(ev.tBank[r], ev);
			if (!Double.isFinite(t) || t < -BAR_FILTER_T_EARLY_NS || t > BAR_FILTER_T_LATE_NS) continue;
			bars[nb] = r;
			dt[nb] = t;
			nb++;
		}
		if (!validStart || nb == 0) return keep;
		if (nb == 1) {
			keep[bars[0]] = true;
			return keep;
		}
		Integer[] ord = new Integer[nb];
		for (int i = 0; i < nb; i++) ord[i] = i;
		Arrays.sort(ord, (ia, ib) -> {
			int ra = bars[ia], rb = bars[ib];
			int cmp = Integer.compare(ev.sector[ra], ev.sector[rb]);
			if (cmp != 0) return cmp;
			cmp = Double.compare(dt[ia], dt[ib]);
			if (cmp != 0) return cmp;
			cmp = Integer.compare(ev.layer[ra], ev.layer[rb]);
			return cmp != 0 ? cmp : Integer.compare(ra, rb);
		});
		int curSec = Integer.MIN_VALUE;
		double dtKept = -1e18;
		for (int idx : ord) {
			int r = bars[idx];
			int sec = ev.sector[r];
			if (sec != curSec || (dt[idx] - dtKept) >= BAR_FILTER_DT_NS) {
				curSec = sec;
				dtKept = dt[idx];
				keep[r] = true;
			}
		}
		if (cfg.barCrosstalkVeto()) {
			// neighbour-bar crosstalk veto: reject a bar hit preceded by an adjacent bar (mod 60) within [-CROSSTALK_WINDOW_NS, 0] ns
			for (int i = 0; i < nb; i++) {
				int ri = bars[i];
				if (!keep[ri]) continue;
				int bi = 4 * ev.sector[ri] + ev.layer[ri];
				int prevBi = (bi + 59) % 60;
				int nextBi = (bi + 1) % 60;
				for (int j = 0; j < nb; j++) {
					if (j == i) continue;
					int rj = bars[j];
					int bj = 4 * ev.sector[rj] + ev.layer[rj];
					if (bj != prevBi && bj != nextBi) continue;
					double dAdj = dt[j] - dt[i];
					if (dAdj <= 0.0 && dAdj >= -CROSSTALK_WINDOW_NS) {
						keep[ri] = false;
						break;
					}
				}
			}
		}
		return keep;
	}

	/** ATOF time wrt event start time; avoids double-subtracting ev.startTime when ev.atofTimeHasStartSub is true, while NaN startTime still yields NaN. */
	public static double timeSinceStart(double time, GFitEvent ev) {
		if (!Double.isFinite(ev.startTime)) return Double.NaN;
		return ev.atofTimeHasStartSub ? time : time - ev.startTime;
	}

	private static double pdfTime(double r, double[] par, TrackState st) {
		tpdf(r, par, st, st.tp3);
		return st.tp3[0];
	}
}
