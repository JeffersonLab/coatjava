package org.jlab.rec.ahdc.GlobalFit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** HitRecovery Kalman-filter error estimate of recovery rows. */
public class GFitHitRecoveryTest {

	/** the safe form clamps its inputs: out-of-range ADC and time give the value at the edge, a NaN time still a finite error. */
	@Test
	public void kfErrorSafeIsClampedAndFinite() {
		double ref0 = HitRecovery.kfErrorSafe(0.0, 0.0);
		assertEquals(ref0, HitRecovery.kfErrorSafe(-25.0, -37.81), 1e-12);
		assertTrue(Double.isFinite(HitRecovery.kfErrorSafe(-5.0, Double.NaN)));
	}
}
