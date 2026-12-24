package org.jlab.rec.ahdc.GlobalFit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Random;
import org.junit.Test;

/** FieldGrid and Propagator in a uniform field: helix shape, energy loss against the stopping tables, restart equivalence. */
public class GFitPropagatorTest {

	private static final int NC = GFitWorkspace.NC;
	private static final double B = 5.0207, BX = -1.05, BY = 0.0;

	private static Propagator prop() {
		return new Propagator(GFitToy.field(-B), MaterialStack.standard(), BX, BY);
	}

	private static double[] state(double d0, double phi, double p, double z0, double theta) {
		double[] u = new double[GFitWorkspace.NPAR];
		u[0] = d0; u[1] = phi; u[2] = Math.log(p); u[3] = z0; u[4] = Math.toRadians(theta);
		return u;
	}

	private static double energy(double p) { return Math.sqrt(p * p + Propagator.MASS * Propagator.MASS); }

	// ---- FieldGrid

	/** bilinear interpolation reproduces a field linear in rho and z; outside the grid the edge value is taken. */
	@Test
	public void fieldInterpolationAndClamping() {
		int nr = 10, nz = 20;
		double drho = 5.0, dz = 10.0, zmin = -100.0, zsh = 3.0;
		double[] br = new double[nr * nz], bz = new double[nr * nz];
		for (int i = 0; i < nr; i++)
			for (int j = 0; j < nz; j++) {
				br[i * nz + j] = 0.01 * (i * drho) + 0.002 * (zmin + j * dz);
				bz[i * nz + j] = -5.0 + 0.003 * (i * drho) - 0.001 * (zmin + j * dz);
			}
		FieldGrid f = FieldGrid.fromArrays(drho, dz, zmin, zsh, nr, nz, br, bz);
		double[] b = new double[3];
		Random rnd = new Random(5);
		for (int n = 0; n < 50; n++) {
			double rho = 1.0 + 40.0 * rnd.nextDouble(), ph = 2 * Math.PI * rnd.nextDouble(), zm = -90.0 + 170.0 * rnd.nextDouble();
			double x = rho * Math.cos(ph), y = rho * Math.sin(ph);
			f.field(x, y, zm - zsh, b);
			double brv = 0.01 * rho + 0.002 * zm, bzv = -5.0 + 0.003 * rho - 0.001 * zm;
			assertEquals(brv * Math.cos(ph), b[0], 1e-12);
			assertEquals(brv * Math.sin(ph), b[1], 1e-12);
			assertEquals(bzv, b[2], 1e-12);
		}
		// beyond the last rho node and z node
		double rmax = (nr - 1) * drho, zmax = zmin + (nz - 1) * dz;
		f.field(2 * rmax, 0.0, zmax + 500.0 - zsh, b);
		assertEquals(0.01 * rmax + 0.002 * zmax, b[0], 1e-12);
		assertEquals(-5.0 + 0.003 * rmax - 0.001 * zmax, b[2], 1e-12);
		f.field(0.0, 10.0, zmin - 500.0 - zsh, b);
		assertEquals(0.0, b[0], 1e-12);
		assertEquals(0.01 * 10.0 + 0.002 * zmin, b[1], 1e-12);
		// on the axis the radial field is zero
		f.field(0.0, 0.0, 0.0, b);
		assertEquals(0.0, b[0], 0.0);
		assertEquals(0.0, b[1], 0.0);
		assertEquals(-5.0 + (-0.001) * zsh, b[2], 1e-12);
	}

	// ---- Propagator

	/** a 2 GeV proton: nodes on the analytic helix (radius p_T / (0.2998 B), constant dz/ds), unit tangent, ends on r = 100 mm. */
	@Test
	public void followsAnalyticHelix() {
		Propagator pr = prop();
		GFitWorkspace ws = new GFitWorkspace(0);
		double d0 = 0.4, phi = 0.9, p = 2.0, z0 = 5.0, th = 75.0;
		double[] u = state(d0, phi, p, z0, th);
		int nn = pr.run(u, ws);
		assertTrue("nodes " + nn, nn > 12);
		assertEquals(0, ws.flags);
		double sinT = Math.sin(Math.toRadians(th)), cosT = Math.cos(Math.toRadians(th));
		double R = p * sinT / (Propagator.KAPPA * B);
		double x0 = BX - d0 * Math.sin(phi), y0 = BY + d0 * Math.cos(phi);
		double cx = x0 - R * Math.sin(phi), cy = y0 + R * Math.cos(phi);
		for (int i = 0; i < nn; i++) {
			double s = ws.out[i * NC], x = ws.out[i * NC + 1], y = ws.out[i * NC + 2], z = ws.out[i * NC + 3];
			assertEquals("radius of curvature, node " + i, R, Math.hypot(x - cx, y - cy), 0.05);
			assertEquals("z advance, node " + i, z0 + s * cosT, z, 1e-3);
			double ux = ws.out[i * NC + 4], uy = ws.out[i * NC + 5], uz = ws.out[i * NC + 6];
			assertEquals(1.0, Math.sqrt(ux * ux + uy * uy + uz * uz), 1e-9);
			assertEquals(cosT, uz, 1e-6);
			double ang = phi + s * sinT / R;
			double dAng = Math.atan2(Math.sin(Math.atan2(uy, ux) - ang), Math.cos(Math.atan2(uy, ux) - ang));
			assertEquals("tangent direction, node " + i, 0.0, dAng, 2e-3);
		}
		int last = nn - 1;
		assertEquals(100.0, Math.hypot(ws.out[last * NC + 1], ws.out[last * NC + 2]), 1e-3);
		double pEnd = ws.out[last * NC + 7];
		assertTrue(pEnd < p && pEnd > 0.9 * p);   // the ATOF material (20 mm) costs a few percent
	}

	/** the momentum never increases along the trajectory and the loss follows the Bethe trend: more at lower momentum. */
	@Test
	public void energyLossOrderedByMomentum() {
		Propagator pr = prop();
		GFitWorkspace ws = new GFitWorkspace(0);
		double[] loss = new double[3];
		double[] ps = {0.6, 1.0, 2.0};
		for (int k = 0; k < 3; k++) {
			int nn = pr.run(state(0.0, 0.5, ps[k], 0.0, 85.0), ws);
			assertEquals(0, ws.flags);
			for (int i = 1; i < nn; i++) assertTrue("node " + i, ws.out[i * NC + 7] <= ws.out[(i - 1) * NC + 7] + 1e-12);
			assertTrue(Math.abs(ws.out[7] - ps[k]) < 1e-12);
			loss[k] = energy(ps[k]) - energy(ws.out[(nn - 1) * NC + 7]);
			assertTrue("loss " + loss[k], loss[k] > 0.0);
		}
		assertTrue(loss[0] > loss[1]);
		assertTrue(loss[1] > loss[2]);
	}

	/** energy lost in the Kapton wall = stopping power x density x path length, from StoppingTables. */
	@Test
	public void wallLossMatchesStoppingPower() {
		Propagator pr = prop();
		MaterialStack stk = pr.stack();
		assertEquals(StoppingTables.KAPTON, stk.mat[1]);
		GFitWorkspace ws = new GFitWorkspace(0);
		double p = 1.0;
		pr.run(state(0.0, 0.5, p, 0.0, 85.0), ws);
		int n0 = ws.regnode[1], n1 = ws.regnode[2];
		assertTrue(n0 >= 0 && n1 > n0);
		double eIn = energy(ws.out[n0 * NC + 7]), eOut = energy(ws.out[n1 * NC + 7]);
		double ds = ws.out[n1 * NC] - ws.out[n0 * NC];
		double t = (eIn - Propagator.MASS) * 1e3;
		double expected = StoppingTables.proton().stop(StoppingTables.KAPTON, t) * stk.rho[1] * 1e-4 * ds;
		assertTrue(ds > 0.05 && ds < 0.07);
		assertEquals(expected, eIn - eOut, 0.1 * expected);
	}

	/** restarting from the snapshot of a kink plane gives bit-identical results to a full run. */
	@Test
	public void restartEqualsFull() {
		Propagator pr = prop();
		MaterialStack stk = pr.stack();
		Random rnd = new Random(11);
		GFitWorkspace wsN = new GFitWorkspace(0), wsF = new GFitWorkspace(0);
		wsN.saveSnapshots = true;
		double[] up = new double[GFitWorkspace.NPAR];
		for (double p : new double[] {0.8, 1.5}) {
			double[] u = state(0.2, 0.4, p, 3.0, 80.0);
			for (int j = 0; j < 10; j++) u[5 + j] = 1e-3 * rnd.nextGaussian();
			pr.run(u, wsN);
			for (int j = 0; j < 10; j++) {
				System.arraycopy(u, 0, up, 0, up.length);
				up[5 + j] += 1e-5;
				int nnF = pr.run(up, wsF);
				int nnR = pr.runRestart(up, j / 2, wsN);
				String id = "p " + p + " kink " + j;
				assertEquals(id, nnF, nnR);
				assertEquals(id, wsF.flags, wsN.flags);
				for (int i = 0; i < nnF * NC; i++)
					assertEquals(id + " node value " + i, Double.doubleToLongBits(wsF.out[i]), Double.doubleToLongBits(wsN.out[i]));
				for (int k = 0; k <= stk.nreg; k++) assertEquals(id, wsF.regnode[k], wsN.regnode[k]);
				for (int k = 0; k < 6; k++) assertEquals(id, Double.doubleToLongBits(wsF.theta0[k]), Double.doubleToLongBits(wsN.theta0[k]));
			}
		}
	}

	/** a kink rotates the direction after its plane: the transverse momentum direction differs by the kink angle. */
	@Test
	public void kinkRotatesDirection() {
		Propagator pr = prop();
		GFitWorkspace ws = new GFitWorkspace(0);
		double[] u0 = state(0.0, 0.5, 2.0, 0.0, 85.0);
		int n0 = pr.run(u0, ws);
		double[] ref = {ws.out[(n0 - 1) * NC + 4], ws.out[(n0 - 1) * NC + 5]};
		double[] u1 = u0.clone();
		u1[5 + 8] = 0.01;      // plane 4, azimuthal component
		int n1 = pr.run(u1, ws);
		double[] got = {ws.out[(n1 - 1) * NC + 4], ws.out[(n1 - 1) * NC + 5]};
		double a0 = Math.atan2(ref[1], ref[0]), a1 = Math.atan2(got[1], got[0]);
		assertTrue("rotation " + (a1 - a0), Math.abs(a1 - a0) > 1e-3);
	}

	// ---- StoppingTables and MaterialStack

	/** the proton stopping power of aluminium follows the Bethe formula at 100 MeV, and falls from 100 MeV to 1 GeV. */
	@Test
	public void stoppingPowerFollowsBethe() {
		StoppingTables t = StoppingTables.proton();
		double me = 0.51099895, mp = 938.272088, zoa = 0.48181, ie = 166e-6;
		double tkin = 100.0, gamma = 1.0 + tkin / mp, b2 = 1.0 - 1.0 / (gamma * gamma);
		double bethe = 0.307075 * zoa / b2 * (Math.log(2.0 * me * b2 * gamma * gamma / ie) - b2);
		assertEquals(bethe, t.stop(StoppingTables.AL, tkin), 0.02 * bethe);
		assertTrue(t.stop(StoppingTables.AL, 100.0) > t.stop(StoppingTables.AL, 1000.0));
		assertTrue(t.stop(StoppingTables.AL, 10.0) > t.stop(StoppingTables.AL, 100.0));
		for (int m = 0; m < StoppingTables.NMAT; m++) {
			for (double tk : new double[] {1.0, 30.0, 300.0, 3000.0}) assertTrue(t.stop(m, tk) > 0.0);
		}
	}

	@Test
	public void rangeTableIsConsistent() {
		StoppingTables t = StoppingTables.proton();
		for (int m = 0; m < StoppingTables.NMAT; m++) {
			double prev = 0.0;
			for (double tk : new double[] {1.0, 3.0, 10.0, 30.0, 100.0, 300.0, 1000.0}) {
				double r = t.rangeG(m, tk);
				assertTrue("material " + m + " T " + tk, r > prev);
				prev = r;
				assertEquals(tk, t.tFromRange(m, r), 1e-3 * tk);
			}
		}
		// range grows by about T / S over a small step: dR = dT / S
		double dt = 0.5, tk = 100.0;
		double dr = t.rangeG(StoppingTables.AL, tk + dt) - t.rangeG(StoppingTables.AL, tk);
		assertEquals(dt / t.stop(StoppingTables.AL, tk + 0.5 * dt), dr, 0.01 * dr);
	}

	@Test
	public void mixtureIsMassWeighted() {
		StoppingTables t = StoppingTables.proton();
		double w = 4.0026 / 48.0126, w2 = 44.0095 / 48.0126;
		for (double tk : new double[] {5.0, 50.0, 500.0}) {
			double expected = w * t.stop(StoppingTables.HE, tk) + w2 * t.stop(StoppingTables.CO2, tk);
			assertEquals(expected, t.stop(StoppingTables.HECO2, tk), 1e-9 * expected);
		}
		assertEquals(0.48181, t.zoa[StoppingTables.AL], 1e-9);
		assertEquals(24.01, t.x0g[StoppingTables.AL], 1e-9);
	}

	@Test
	public void stackIsAContiguousCylinderSet() {
		MaterialStack k = MaterialStack.standard();
		assertEquals(6, k.npl);
		assertEquals(3.0, k.rOut[0], 0.0);
		assertEquals(3.0 + MaterialStack.WALL_UM * 1e-3, k.rOut[1], 1e-12);
		assertEquals(100.0, k.rOut[k.nreg - 1], 0.0);
		for (int i = 1; i < k.nreg; i++) {
			assertTrue(k.rOut[i] > k.rOut[i - 1]);
			assertTrue(k.nst[i] >= 1);
			assertTrue(k.rho[i] > 0.0);
		}
		for (int i = 1; i < k.planeR.length; i++) assertTrue(k.planeR[i] > k.planeR[i - 1]);
		int planes = 0;
		for (int i = 0; i < k.nreg; i++) if (k.pla[i] >= 0) planes++;
		assertEquals(k.npl, planes);
		MaterialStack thick = MaterialStack.standard(100.0);
		assertEquals(3.1, thick.rOut[1], 1e-12);
		assertTrue(MaterialStack.standard(100.0) == thick);
	}
}
