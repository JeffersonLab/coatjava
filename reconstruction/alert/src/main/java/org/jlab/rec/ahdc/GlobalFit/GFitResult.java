package org.jlab.rec.ahdc.GlobalFit;

import java.util.Arrays;

/**
 * Result of one track fit in the internal u-space (state u = d0, phi0,
 * ln p, z0, theta, 10 kinks; covariance C = 2 H^-1, 15 x 15 row-major), cost, status, flags, counters and the per-hit
 * (d, s, l). Mutable and reusable: {@link #clear()} resets it; arrays have room for maxHits + 8 hits.
 */
public final class GFitResult {
	/** flag bit indicating track failed clean-hit quality cuts in high-rate mode (status preserved; non-destructive bit). */
	public static final int FLAG_QUALITY_FAIL = 1024;

	public final double[] u = new double[GFitConfig.NPAR];
	public final double[] cov = new double[GFitConfig.NPAR * GFitConfig.NPAR];
	public final double[] theta0 = new double[GFitConfig.NPL];
	public double cost, dcost2;
	public int status, flags, niter, nstart, nmin, startWon;
	/** number of hits of the final hit set and per hit: d, s, l, kind, row in event (-1 missing wire), wire. */
	public int nh;
	public final double[] hitD, hitS, hitL;
	public final int[] hitKind, hitRow, hitWire;
	/** tag-blind wire-hit quality summary: clean wire hit count and RMS standardized residual pull (NaN unless status == 0). */
	public int nCleanHits;
	public double rmsPull = Double.NaN;

	public GFitResult(int maxHits) {
		int n = maxHits + GFitConfig.NADD;
		hitD = new double[n]; hitS = new double[n]; hitL = new double[n];
		hitKind = new int[n]; hitRow = new int[n]; hitWire = new int[n];
	}

	public void clear() {
		Arrays.fill(u, 0.0); Arrays.fill(cov, 0.0); Arrays.fill(theta0, 0.0);
		cost = 0.0; dcost2 = 0.0;
		status = 0; flags = 0; niter = 0; nstart = 0; nmin = 0; startWon = 0; nh = 0;
		Arrays.fill(hitD, 0.0); Arrays.fill(hitS, 0.0); Arrays.fill(hitL, 0.0);
		Arrays.fill(hitKind, 0); Arrays.fill(hitRow, 0); Arrays.fill(hitWire, 0);
		nCleanHits = 0; rmsPull = Double.NaN;
	}

	/** all fields of src into this result (same capacity). */
	public void copyFrom(GFitResult src) {
		System.arraycopy(src.u, 0, u, 0, u.length); System.arraycopy(src.cov, 0, cov, 0, cov.length);
		System.arraycopy(src.theta0, 0, theta0, 0, theta0.length);
		cost = src.cost; dcost2 = src.dcost2;
		status = src.status; flags = src.flags; niter = src.niter; nstart = src.nstart; nmin = src.nmin; startWon = src.startWon; nh = src.nh;
		System.arraycopy(src.hitD, 0, hitD, 0, hitD.length); System.arraycopy(src.hitS, 0, hitS, 0, hitS.length);
		System.arraycopy(src.hitL, 0, hitL, 0, hitL.length); System.arraycopy(src.hitKind, 0, hitKind, 0, hitKind.length);
		System.arraycopy(src.hitRow, 0, hitRow, 0, hitRow.length); System.arraycopy(src.hitWire, 0, hitWire, 0, hitWire.length);
		nCleanHits = src.nCleanHits; rmsPull = src.rmsPull;
	}

	/** momentum [GeV]. */
	public double p() { return Math.exp(u[2]); }
}
