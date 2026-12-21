package org.jlab.rec.ahdc.GlobalFit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Random;
import org.junit.Test;

/** CellGeometry on a synthetic wire set, and the helix model against closed forms. */
public class GFitGeometryTest {

	@Test
	public void wireTableFromEnds() {
		CellGeometry c = GFitToy.geometry();
				assertEquals(0, c.layoff[0]);
		assertEquals(576, c.layoff[8]);
		double[] rad = {32., 38., 42., 48., 52., 58., 62., 68.};
		for (int g = 0; g < c.layoff[8]; g++) {
			double dx = c.we[3 * g] - c.wo[3 * g], dy = c.we[3 * g + 1] - c.wo[3 * g + 1], dz = c.we[3 * g + 2] - c.wo[3 * g + 2];
			double n = Math.sqrt(dx * dx + dy * dy + dz * dz);
			assertEquals(dx / n, c.wu[3 * g], 1e-14);
			assertEquals(dy / n, c.wu[3 * g + 1], 1e-14);
			assertEquals(dz / n, c.wu[3 * g + 2], 1e-14);
			int li = c.layerOf(g);
			assertTrue(g >= c.layoff[li] && g < c.layoff[li + 1]);
			assertEquals(Math.PI * rad[li] / (c.layoff[li + 1] - c.layoff[li]), c.half[g], 1e-12);
		}
		for (int l = 0; l < 8; l++) assertEquals(rad[l], c.lrad[l], 1e-12);
	}

	/** signed cell distance: positive inside, negative outside, gradient and z derivative against central differences. */
	@Test
	public void cellEval() {
		CellGeometry c = GFitToy.geometry();
		int li = 0, w = 5, g = c.layoff[li] + w;
		double z = c.z0;
		double x0 = c.wo[3 * g], y0 = c.wo[3 * g + 1], rr = Math.hypot(x0, y0);
		double[] r4 = new double[4];
		c.eval(li, w, x0, y0, z, r4);
		assertTrue("wire inside its cell: " + r4[0], r4[0] > 1.0 && r4[0] < 2.5);
		c.eval(li, w, x0 * (rr + 10.0) / rr, y0 * (rr + 10.0) / rr, z, r4);
		assertTrue("outside: " + r4[0], r4[0] < 0.0);
		// a point 0.7 mm outward of the wire end and 0.4 mm along the azimuth: the nearest edge is the outer boundary, 1.3 mm away
		double px = x0 * (rr + 0.7) / rr - 0.4 * y0 / rr, py = y0 * (rr + 0.7) / rr + 0.4 * x0 / rr, pz = z;
		c.eval(li, w, px, py, pz, r4);
		double h = 1e-4;
		double[] a = new double[4], b = new double[4];
		c.eval(li, w, px + h, py, pz, a);
		c.eval(li, w, px - h, py, pz, b);
		assertEquals((a[0] - b[0]) / (2 * h), r4[1], 1e-6);
		c.eval(li, w, px, py + h, pz, a);
		c.eval(li, w, px, py - h, pz, b);
		assertEquals((a[0] - b[0]) / (2 * h), r4[2], 1e-6);
		c.eval(li, w, px, py, pz + h, a);
		c.eval(li, w, px, py, pz - h, b);
		assertEquals((a[0] - b[0]) / (2 * h), r4[3], 1e-6);
		double gn = Math.hypot(r4[1], r4[2]);
		assertEquals(1.0, gn, 1e-9);
	}

	@Test
	public void helixJacobian() {
		double bz = 5.0207, bx = -1.05, by = 0.0;
		Random rnd = new Random(7);
		double[] o = new double[9], jac = new double[15], xp = new double[5], xm = new double[5];
		double[] a = new double[9], b = new double[9];
		for (int n = 0; n < 20; n++) {
			double p = 0.15 + 0.45 * rnd.nextDouble(), th = Math.toRadians(40 + 100 * rnd.nextDouble());
			double[] x = {4 * rnd.nextDouble() - 2, 2 * Math.PI * rnd.nextDouble() - Math.PI, Math.log(p), 200 * rnd.nextDouble() - 100, th};
			double s = 30 + 90 * rnd.nextDouble();
			HelixModel.dpdx(x, s, bz, jac);
			double[] h = {1e-4, 1e-6, 1e-6, 1e-4, 1e-6};
			for (int j = 0; j < 5; j++) {
				System.arraycopy(x, 0, xp, 0, 5);
				System.arraycopy(x, 0, xm, 0, 5);
				xp[j] += h[j];
				xm[j] -= h[j];
				HelixModel.pt(xp, s, bz, bx, by, a);
				HelixModel.pt(xm, s, bz, bx, by, b);
				for (int k = 0; k < 3; k++) {
					double fd = (a[k] - b[k]) / (2 * h[j]);
					double an = jac[3 * j + k];
					assertEquals("state " + n + " param " + j + " comp " + k, fd, an, 1e-6 * Math.max(Math.abs(an), 1.0));
				}
			}
			// radius of the helix: p_T / (0.2998 B)
			assertEquals(1000.0 * p * Math.sin(th) / (0.299792458 * bz), HelixModel.pt(x, s, bz, bx, by, o), 1e-9);
		}
	}

	/** points of the helix stay on the circle of radius R about the centre; the tangent is a unit vector. */
	@Test
	public void helixIsACircle() {
		double bz = 5.0, bx = 0.3, by = -0.2;
		double[] x = {0.5, 1.1, Math.log(0.5), 10.0, Math.toRadians(70)};
		double[] o = new double[9];
		double R = HelixModel.pt(x, 0.0, bz, bx, by, o);
		double cx = bx - x[0] * Math.sin(x[1]) - R * Math.sin(x[1]), cy = by + x[0] * Math.cos(x[1]) + R * Math.cos(x[1]);
		for (double s = 0.0; s < 120.0; s += 7.0) {
			HelixModel.pt(x, s, bz, bx, by, o);
			assertEquals(R, Math.hypot(o[0] - cx, o[1] - cy), 1e-9);
			assertEquals(10.0 + s / Math.tan(x[4]), o[2], 1e-9);
			assertEquals(1.0, Math.hypot(o[3], o[4]), 1e-12);
		}
	}

	/**
	 * Wire perpendicular to the helix tangent at arc length s0 and offset by dist along T x U: the closest approach is dist at
	 * s0, and the derivatives of the distance with respect to the state are those of the envelope.
	 */
	@Test
	public void hhitAgainstConstruction() {
		double bz = 5.0207, bx = -1.05, by = 0.0, dist = 2.0, s0 = 45.0;
		double[] x = {0.5, 0.3, Math.log(0.5), 8.0, Math.toRadians(80)};
		double[] o = new double[9];
		HelixModel.pt(x, s0, bz, bx, by, o);
		double tx = o[3], ty = o[4], tz = o[5];
		// U = T x z (horizontal, orthogonal to T), n = T x U
		double ux = ty, uy = -tx, uz = 0.0, un = Math.hypot(ux, uy);
		ux /= un; uy /= un;
		double nx = ty * uz - tz * uy, ny = tz * ux - tx * uz, nz = tx * uy - ty * ux, nn = Math.sqrt(nx * nx + ny * ny + nz * nz);
		nx /= nn; ny /= nn; nz /= nn;
		double[] wo = {o[0] + dist * nx, o[1] + dist * ny, o[2] + dist * nz};
		double[] wu = {ux, uy, uz};
		double[] o2 = new double[9], jx = new double[5], j53 = new double[15], sa = new double[1];
		double d = HelixModel.hhit(x, wo, wu, 0, bz, bx, by, o2, -1.0, true, jx, j53, sa);
		assertEquals(dist, Math.abs(d), 1e-7);
		assertEquals(s0, sa[0], 1e-5);
		// warm start gives the same
		double d2 = HelixModel.hhit(x, wo, wu, 0, bz, bx, by, o2, s0 + 2.0, false, jx.clone(), j53, sa);
		assertEquals(d, d2, 1e-8);
		double[] xp = new double[5], xm = new double[5];
		double[] h = {1e-5, 1e-6, 1e-6, 1e-5, 1e-6};
		double[] jx2 = new double[5];
		for (int j = 0; j < 5; j++) {
			System.arraycopy(x, 0, xp, 0, 5);
			System.arraycopy(x, 0, xm, 0, 5);
			xp[j] += h[j];
			xm[j] -= h[j];
			double dp = HelixModel.hhit(xp, wo, wu, 0, bz, bx, by, o2, s0, false, jx2, j53, sa);
			double dm = HelixModel.hhit(xm, wo, wu, 0, bz, bx, by, o2, s0, false, jx2, j53, sa);
			assertEquals("param " + j, (dp - dm) / (2 * h[j]), jx[j], 1e-5 * Math.max(1.0, Math.abs(jx[j])));
		}
	}
}
