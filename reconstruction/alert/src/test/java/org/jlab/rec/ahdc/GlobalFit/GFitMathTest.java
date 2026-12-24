package org.jlab.rec.ahdc.GlobalFit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.apache.commons.math3.special.Erf;
import org.junit.Test;

/** GFitMath.erfc against closed-form values, the symmetry erfc(-x) = 2 - erfc(x) and commons-math3 Erf.erfc. */
public class GFitMathTest {

	@Test
	public void knownValues() {
		assertEquals(1.0, GFitMath.erfc(0.0), 1e-15);
		assertEquals(0.15729920705028513, GFitMath.erfc(1.0), 1e-15);
		assertEquals(0.004677734981047266, GFitMath.erfc(2.0), 1e-17);
		assertEquals(0.4795001221869535, GFitMath.erfc(0.5), 1e-15);
		assertEquals(1.0 + 0.8427007929497149, GFitMath.erfc(-1.0), 1e-15);
	}

	@Test
	public void specialValues() {
		assertEquals(0.0, GFitMath.erfc(Double.POSITIVE_INFINITY), 0.0);
		assertEquals(2.0, GFitMath.erfc(Double.NEGATIVE_INFINITY), 0.0);
		assertTrue(Double.isNaN(GFitMath.erfc(Double.NaN)));
		assertEquals(0.0, GFitMath.erfc(30.0), 0.0);
		assertEquals(2.0, GFitMath.erfc(-30.0), 1e-12);
	}

	@Test
	public void symmetryAndMonotonic() {
		double prev = Double.POSITIVE_INFINITY;
		for (double x = -6.0; x <= 6.0; x += 0.0625) {
			double v = GFitMath.erfc(x);
			// the tails round to exactly 0 and 2, so strict decrease is only required in between
			assertTrue("monotonic at " + x, Math.abs(x) > 4.0 ? v <= prev : v < prev);
			prev = v;
			assertEquals("symmetry at " + x, 2.0 - v, GFitMath.erfc(-x), 4e-16);
		}
	}

	/** every branch of the piecewise approximation (|x| below 0.84375, 1.25, 1/0.35 and 28) against commons-math3. */
	@Test
	public void agreesWithCommonsMath() {
		for (double x = -5.0; x <= 12.0; x += 0.01) {
			double ref = Erf.erfc(x);
			double got = GFitMath.erfc(x);
			assertEquals("x = " + x, ref, got, 1e-12 * Math.max(Math.abs(ref), 1e-300) + 1e-300);
		}
		for (double x : new double[] {0.84375, 1.25, 1.0 / 0.35, 0.84374, 1.2499, 2.8571}) {
			assertEquals("x = " + x, Erf.erfc(x), GFitMath.erfc(x), 1e-12 * Erf.erfc(x));
		}
	}
}
