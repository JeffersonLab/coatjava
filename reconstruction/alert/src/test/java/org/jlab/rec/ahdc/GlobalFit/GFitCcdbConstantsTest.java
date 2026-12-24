package org.jlab.rec.ahdc.GlobalFit;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jlab.rec.alert.AlertTier1;
import org.jlab.utils.groups.IndexedTable;
import org.junit.Test;

/** CcdbConstants on in-memory tables with made-up values. */
public class GFitCcdbConstantsTest {

	private static final String[] SPATIAL = {"wz_len", "wz_sig", "wz_off", "row_w", "wphi_sig", "wphi_off", "bz_off", "bz_sig1",
		"bz_sig2", "bz_f2", "bphi_sig", "bphi_off", "eta_w", "eta_b", "rho_w", "rho_b"};
	private static final String[] TIME = {"off", "s1", "s2", "f2", "mlate", "slate", "flate", "fbg"};

	private static IndexedTable xy(double x, double y) {
		IndexedTable t = new IndexedTable(3, "x_offset:y_offset");
		t.addEntry(0, 0, 0);
		t.setDoubleValue(x, "x_offset", 0, 0, 0);
		t.setDoubleValue(y, "y_offset", 0, 0, 0);
		return t;
	}

	/** beam (0.05, -0.02) cm; spatial column i has the value 1 + i, time column j the value 100 + j. */
	private static Map<String, IndexedTable> tables() {
		Map<String, IndexedTable> m = new HashMap<>();
		m.put(CcdbConstants.BEAM, xy(0.05, -0.02));

		String[] names = new String[SPATIAL.length + 1 + TIME.length];
		for (int i = 0; i < SPATIAL.length; i++) names[i] = SPATIAL[i];
		names[SPATIAL.length] = "t_win";
		for (int i = 0; i < TIME.length; i++) names[SPATIAL.length + 1 + i] = "t_" + TIME[i];
		IndexedTable pos = new IndexedTable(3, String.join(":", names));
		pos.addEntry(0, 0, 0);
		for (int i = 0; i < SPATIAL.length; i++) pos.setDoubleValue(1.0 + i, SPATIAL[i], 0, 0, 0);
		pos.setDoubleValue(1.25, "t_win", 0, 0, 0);
		for (int j = 0; j < TIME.length; j++) pos.setDoubleValue(100.0 + j, "t_" + TIME[j], 0, 0, 0);
		m.put(CcdbConstants.ATOF_POSITION, pos);

		IndexedTable bar = new IndexedTable(3, "offset:scale");
		for (int b = 0; b < 60; b++) {
			bar.addEntry(b / 4, b % 4, 10);
			bar.setDoubleValue(0.1 * b, "offset", b / 4, b % 4, 10);
			bar.setDoubleValue(1.0 + 0.001 * b, "scale", b / 4, b % 4, 10);
		}
		m.put(CcdbConstants.ATOF_BAR_Z, bar);
		return m;
	}

	@Test
	public void beamPositionInMillimetres() {
		Map<String, IndexedTable> m = tables();
		CcdbConstants c = new CcdbConstants((run, name) -> m.get(name));
		assertArrayEquals(new double[] {0.5, -0.2}, c.beamXY(1, false), 1e-12);
	}

	/** the ALERT offset is in cm and is added to the beam position, component by component, with its own sign. */
	@Test
	public void beamOffsetIsAdded() {
		Map<String, IndexedTable> m = tables();
		m.put(CcdbConstants.BEAM_OFFSET, xy(-0.15, 0.03));
		CcdbConstants c = new CcdbConstants((run, name) -> m.get(name));
		assertArrayEquals(new double[] {-1.0, 0.1}, c.beamXY(1, false), 1e-12);
		assertArrayEquals("no offset in simulation", new double[] {0.5, -0.2}, c.beamXY(1, true), 1e-12);
	}

	/** the offset is no substitute for the beam position, which stays required. */
	@Test
	public void beamOffsetAloneIsNotEnough() {
		Map<String, IndexedTable> m = new HashMap<>(Map.of(CcdbConstants.BEAM_OFFSET, xy(-0.15, 0.03)));
		assertThrows(CcdbConstants.MissingTableException.class, () -> new CcdbConstants((run, name) -> m.get(name)).beamXY(1, false));
	}

	@Test
	public void atofPositionParsing() {
		Map<String, IndexedTable> m = tables();
		CcdbConstants c = new CcdbConstants((run, name) -> m.get(name));
		AtofPositionTable t = c.atofPosition(1);
		double[] p = t.par();
		assertEquals(AtofPositionTable.NP, p.length);
		for (int i = 0; i < SPATIAL.length; i++) assertEquals(SPATIAL[i], 1.0 + i, p[i], 0.0);
		assertEquals(1.25, p[AtofTerm.P_TWIN], 0.0);
		for (int j = 0; j < TIME.length; j++) assertEquals(TIME[j], 100.0 + j, p[AtofTerm.P_TOFF + j], 0.0);
		assertEquals(1.0, p[AtofTerm.P_BARON], 0.0);
		assertEquals(AlertTier1.on() ? 1.0 : 0.0, p[AtofTerm.P_FORCEW], 0.0);
		for (int b = 0; b < 60; b++) {
			assertEquals(0.1 * b, t.recalOffset()[b], 1e-12);
			assertEquals(1.0 + 0.001 * b, t.recalScale()[b], 1e-12);
		}
	}

	@Test
	public void missingTableIsReported() {
		String gone = CcdbConstants.BEAM;
		Map<String, IndexedTable> m = tables();
		m.remove(gone);
		CcdbConstants c = new CcdbConstants((run, name) -> m.get(name));
		try {
			c.beamXY(1, false);
			fail("no exception for missing " + gone);
		} catch (CcdbConstants.MissingTableException e) {
			assertEquals(List.of(gone), e.tables());
			assertTrue(e.getMessage().contains(gone));
		}
	}

	/** gfit_bar_z absent: offset 0, scale 1, bit-identical to a present table holding those values. */
	@Test
	public void absentBarZIsNeutral() {
		Map<String, IndexedTable> present = tables(), absent = tables();
		IndexedTable bar = present.get(CcdbConstants.ATOF_BAR_Z);
		for (int b = 0; b < 60; b++) {
			bar.setDoubleValue(0.0, "offset", b / 4, b % 4, 10);
			bar.setDoubleValue(1.0, "scale", b / 4, b % 4, 10);
		}
		absent.remove(CcdbConstants.ATOF_BAR_Z);
		AtofPositionTable p = new CcdbConstants((run, name) -> present.get(name)).atofPosition(1);
		AtofPositionTable a = new CcdbConstants((run, name) -> absent.get(name)).atofPosition(1);
		assertArrayEquals(p.par(), a.par(), 0.0);
		assertArrayEquals(p.recalOffset(), a.recalOffset(), 0.0);
		assertArrayEquals(p.recalScale(), a.recalScale(), 0.0);
	}

	/** a bar without a row in a present gfit_bar_z: offset 0, scale 1; the other bars keep their values. */
	@Test
	public void missingBarZRowIsNeutral() {
		Map<String, IndexedTable> m = tables();
		IndexedTable bar = new IndexedTable(3, "offset:scale");
		bar.addEntry(0, 1, 10);
		bar.setDoubleValue(2.5, "offset", 0, 1, 10);
		bar.setDoubleValue(1.1, "scale", 0, 1, 10);
		m.put(CcdbConstants.ATOF_BAR_Z, bar);
		AtofPositionTable t = new CcdbConstants((run, name) -> m.get(name)).atofPosition(1);
		for (int b = 0; b < 60; b++) {
			assertEquals(b == 1 ? 2.5 : 0.0, t.recalOffset()[b], 0.0);
			assertEquals(b == 1 ? 1.1 : 1.0, t.recalScale()[b], 0.0);
		}
	}

	/** gfit_position absent: no ATOF term, bit-identical to a present table with eta_w = eta_b = 0 (all other values 1). */
	@Test
	public void absentPositionHasNoAtofTerm() {
		Map<String, IndexedTable> present = tables(), absent = tables();
		IndexedTable pos = present.get(CcdbConstants.ATOF_POSITION);
		for (String col : new String[] {"wz_len", "wz_sig", "wz_off", "row_w", "wphi_sig", "wphi_off", "bz_off", "bz_sig1", "bz_sig2",
			"bz_f2", "bphi_sig", "bphi_off", "eta_w", "eta_b", "rho_w", "rho_b", "t_win", "t_off", "t_s1", "t_s2", "t_f2", "t_mlate",
			"t_slate", "t_flate", "t_fbg"})
			pos.setDoubleValue(col.startsWith("eta_") ? 0.0 : 1.0, col, 0, 0, 0);
		absent.remove(CcdbConstants.ATOF_POSITION);
		AtofPositionTable p = new CcdbConstants((run, name) -> present.get(name)).atofPosition(1);
		AtofPositionTable a = new CcdbConstants((run, name) -> absent.get(name)).atofPosition(1);
		assertArrayEquals(p.par(), a.par(), 0.0);
		assertArrayEquals(p.recalOffset(), a.recalOffset(), 0.0);
		assertArrayEquals(p.recalScale(), a.recalScale(), 0.0);
		// a present table without the row (0, 0, 0) reads as zeros, which are no parameters either
		absent.put(CcdbConstants.ATOF_POSITION, new IndexedTable(3, "eta_w/D:eta_b/D"));
		CcdbConstants noRow = new CcdbConstants((run, name) -> absent.get(name));
		assertArrayEquals(p.par(), noRow.atofPosition(1).par(), 0.0);
		assertEquals(false, noRow.hasAtofPosition(1));
		assertEquals(true, new CcdbConstants((run, name) -> present.get(name)).hasAtofPosition(1));
		assertEquals(0.0, a.par()[AtofTerm.P_ETAW], 0.0);
		assertEquals(0.0, a.par()[AtofTerm.P_ETAB], 0.0);
	}
}
