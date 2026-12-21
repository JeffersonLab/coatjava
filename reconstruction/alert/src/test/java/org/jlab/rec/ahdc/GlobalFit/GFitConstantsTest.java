package org.jlab.rec.ahdc.GlobalFit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Map;
import org.junit.Test;

public class GFitConstantsTest {

	private static final String[] THREE = {"/geometry/beam/position"};
	private static final String[] TIME = {"/calibration/alert/ahdc/time_offsets", "/calibration/alert/ahdc/time_to_distance_wire"};

	@Test
	public void requiredTables() {
		Map<String, Integer> off = GFitConstants.requiredTables(false);
		assertEquals(1, off.size());
		for (String t : THREE) assertEquals(Integer.valueOf(GFitConstants.DEPTH), off.get(t));
		for (String t : TIME) assertFalse(off.containsKey(t));
		Map<String, Integer> on = GFitConstants.requiredTables(true);
		assertEquals(3, on.size());
		for (String t : THREE) assertTrue(on.containsKey(t));
		for (String t : TIME) assertEquals(Integer.valueOf(GFitConstants.DEPTH), on.get(t));
	}

	@Test
	public void tableNamesMatchCcdbConstants() {
		Map<String, Integer> m = GFitConstants.requiredTables(false);
		assertTrue(m.containsKey(CcdbConstants.BEAM));
		assertFalse(m.containsKey(CcdbConstants.ATOF_POSITION));      // optional tables
		assertFalse(m.containsKey(CcdbConstants.ATOF_BAR_Z));
	}
}
