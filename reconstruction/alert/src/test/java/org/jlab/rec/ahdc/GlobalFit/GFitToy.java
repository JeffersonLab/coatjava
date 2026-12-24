package org.jlab.rec.ahdc.GlobalFit;

import java.util.Random;

/**
 * Synthetic detector and track generator shared by the GlobalFit tests: a uniform solenoid field, eight layers of twisted
 * wires and toy hits made from the propagated trajectory of known parameters. Nothing here is derived from data.
 */
final class GFitToy {

	/** electron-vertex z of the toy track [mm], also the truth z0. */
	static final double ZE = 5.0;
	/** nominal hit sigma stored in the toy hits [mm]. */
	static final double HSIG = 0.25;
	private static final int[] NW = {47, 56, 56, 72, 72, 87, 87, 99};
	private static final double[] RAD = {32., 38., 42., 48., 52., 58., 62., 68.};
	/** azimuth advance of a wire from the first to the second end plate [rad], alternating sign by layer. */
	private static final double TWIST = 0.6;

	private GFitToy() {}

	/** uniform field of z component {@code bz} [T] on a grid covering rho up to 200 mm and z in [-500, 500] mm. */
	static FieldGrid field(double bz) {
		int nr = 41, nz = 101;
		double[] br = new double[nr * nz], bzv = new double[nr * nz];
		java.util.Arrays.fill(bzv, bz);
		return FieldGrid.fromArrays(5.0, 10.0, -500.0, 0.0, nr, nz, br, bzv);
	}

	/** beam x of the toy, mm (an off-axis beam exercises the beam terms) */
	static final double BEAM_X = -1.05;

	/** end plates of the toy wires, mm */
	static final double Z0 = -188.0, Z1 = 162.5;

	/** 8 layers of 47 ... 99 straight wires at the nominal layer radii, twisted by +-TWIST between the end plates. */
	static CellGeometry geometry() {
		int[] layoff = new int[9];
		for (int l = 0; l < 8; l++) layoff[l + 1] = layoff[l] + NW[l];
		int n = layoff[8];
		double[] wo = new double[3 * n], we = new double[3 * n];
		for (int l = 0; l < 8; l++) {
			for (int i = 0; i < NW[l]; i++) {
				int g = layoff[l] + i;
				double phi = 2.0 * Math.PI * i / NW[l], phe = phi + (l % 2 == 0 ? TWIST : -TWIST);
				wo[3 * g] = RAD[l] * Math.cos(phi); wo[3 * g + 1] = RAD[l] * Math.sin(phi); wo[3 * g + 2] = Z0;
				we[3 * g] = RAD[l] * Math.cos(phe); we[3 * g + 1] = RAD[l] * Math.sin(phe); we[3 * g + 2] = Z1;
			}
		}
		return CellGeometry.fromWireEnds(wo, we, layoff);
	}

	/** proton propagator in the uniform field whose helix model (cfg.bz) agrees with it; the field points along -z as in the AHDC frame. */
	static Propagator propagator(GFitConfig cfg) {
		return new Propagator(field(-cfg.bz()), MaterialStack.standard(), cfg.beamX(), cfg.beamY());
	}

	/** truth state (d0, phi0, ln p, z0, theta, 10 kinks): p = 0.4 GeV, theta = 85 deg, z0 = ZE. */
	static double[] truth() {
		double[] u = new double[GFitWorkspace.NPAR];
		u[1] = 0.7; u[2] = Math.log(0.4); u[3] = ZE; u[4] = Math.toRadians(85.0);
		return u;
	}

	/**
	 * Toy track: in each layer the wire with the smallest closest approach to the propagated trajectory of {@code u}, when that
	 * distance is below 0.85 of the half pitch. The drift distance is that closest approach, smeared by {@code sigma} when
	 * {@code smear} is not null. The seed is the one given.
	 */
	static GFitTrack track(Propagator prop, CellGeometry geo, double[] u, double sigma, Random smear, double seedPhi, double seedP,
			double seedTheta, double seedZ) {
		GFitWorkspace ws = new GFitWorkspace(0);
		int nn = prop.run(u, ws);
		double[] gs = new double[GFitWorkspace.NMAX], ds = new double[GFitWorkspace.NMAX], r = new double[11];
		int[] hg = new int[8];
		double[] hm = new double[8];
		int n = 0;
		for (int li = 0; li < 8; li++) {
			int best = -1;
			double bd = 1e300;
			for (int g = geo.layoff[li]; g < geo.layoff[li + 1]; g++) {
				int f = HitTerm.pca1(ws.out, nn, geo.wo, geo.we, g, gs, ds, r);
				if (f == 0 && Math.abs(r[0]) < bd) {
					bd = Math.abs(r[0]);
					best = g;
				}
			}
			if (best >= 0 && bd < 0.85 * geo.half[best]) {
				hg[n] = best;
				hm[n] = Math.max(0.0, smear == null ? bd : bd + sigma * smear.nextGaussian());
				n++;
			}
		}
		int[] g = java.util.Arrays.copyOf(hg, n), zeros = new int[n], rows = new int[n];
		double[] m = java.util.Arrays.copyOf(hm, n), sig = new double[n], half = new double[n];
		for (int k = 0; k < n; k++) {
			sig[k] = HSIG;
			half[k] = geo.half[g[k]];
			rows[k] = k;
		}
		return new GFitTrack(0, g, m, sig, half, zeros, zeros.clone(), rows, seedPhi, seedP, seedTheta, seedZ);
	}

	/** ATOF table without any contribution: both layers have zero hit probability, so the term is identically 0. */
	static AtofPositionTable silentAtofTable() {
		double[] p = new double[AtofTerm.NP];
		p[AtofTerm.P_WZLEN] = 100.0; p[AtofTerm.P_WZSIG] = 1.0; p[AtofTerm.P_ROWW] = 0.1; p[AtofTerm.P_WPSIG] = 0.05;
		p[AtofTerm.P_BZS1] = 1.0; p[AtofTerm.P_BZS2] = 2.0; p[AtofTerm.P_BPSIG] = 0.05;
		p[AtofTerm.P_RHOW] = 1.0; p[AtofTerm.P_RHOB] = 1.0;
		p[AtofTerm.P_TWIN] = 1.0; p[AtofTerm.P_BARON] = 1.0; p[AtofTerm.P_FORCEW] = 1.0; p[AtofTerm.P_ZMID] = 1.0;
		double[] scale = new double[AtofPositionTable.NBAR];
		java.util.Arrays.fill(scale, 1.0);
		return new AtofPositionTable(p, new double[AtofPositionTable.NBAR], scale);
	}

	/** event without ATOF rows and without recovery pool. */
	static GFitEvent emptyEvent() {
		GFitEvent ev = new GFitEvent();
		ev.ze = ZE;
		ev.startTime = 0.0;
		return ev;
	}
}
