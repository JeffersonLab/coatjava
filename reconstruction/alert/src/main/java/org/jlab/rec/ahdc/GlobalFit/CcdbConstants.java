package org.jlab.rec.ahdc.GlobalFit;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToDoubleFunction;
import org.jlab.rec.alert.AlertTier1;
import org.jlab.utils.groups.IndexedTable;

/**
 * {@link GFitConstants} read from CCDB tables. The tables come through a {@link TableSource} that the caller provides
 * (the ALERT engine passes its constants lookup); this class is the only one of the package that knows
 * {@link IndexedTable}. The beam position is 10 x (/geometry/beam/position + /geometry/alert/ahdc/beam_offset), cm to mm,
 * index (0, 0, 0); the second table is optional, and without it, without its row, or in simulation the offset is zero. The ATOF table comes from
 * /calibration/alert/atof/gfit_position and gfit_bar_z; its time columns
 * {@code t_off ... t_fbg} are the bank-time entries of the position table.
 * <p>
 * The two ATOF tables are optional. Without gfit_position, or its row (0, 0, 0), the ATOF term contributes nothing (response eta_w = eta_b = 0,
 * all other values 1, as a present table with those values); without gfit_bar_z, or for a bar
 * with no row in it, the bar recalibration has offset 0 and scale 1. A value asked for from the beam table when the source does not have it (null) throws {@link MissingTableException}.
 */
public final class CcdbConstants implements GFitConstants {

	public static final String BEAM = "/geometry/beam/position", BEAM_OFFSET = "/geometry/alert/ahdc/beam_offset",
		ATOF_POSITION = "/calibration/alert/atof/gfit_position", ATOF_BAR_Z = "/calibration/alert/atof/gfit_bar_z";

	private static final String[] BEAM_TABLES = {BEAM};

	/** run and table name to the table of that run, null when CCDB has none. */
	@FunctionalInterface
	public interface TableSource {
		IndexedTable table(int run, String name);
	}

	/** a table of the fit is not in CCDB for the run; {@link #tables()} names them. */
	public static final class MissingTableException extends RuntimeException {
		private static final long serialVersionUID = 1L;
		private final transient List<String> tables;

		MissingTableException(int run, List<String> tables) {
			super("CCDB table(s) missing for run " + run + ": " + String.join(", ", tables));
			this.tables = tables;
		}

		public List<String> tables() { return tables; }
	}

	private final TableSource source;

	/** constants read through {@code source}. */
	public CcdbConstants(TableSource source) {
		this.source = source;
	}

	private IndexedTable[] tables(int run, String[] names) {
		IndexedTable[] t = new IndexedTable[names.length];
		List<String> m = new ArrayList<>();
		for (int i = 0; i < names.length; i++) {
			t[i] = source.table(run, names[i]);
			if (t[i] == null) m.add(names[i]);
		}
		if (!m.isEmpty()) throw new MissingTableException(run, m);
		return t;
	}

	@Override
	public double[] beamXY(int run, boolean simulation) {
		IndexedTable beam = tables(run, BEAM_TABLES)[0], offset = simulation ? null : source.table(run, BEAM_OFFSET);
		double x = beam.getDoubleValue("x_offset", 0, 0, 0), y = beam.getDoubleValue("y_offset", 0, 0, 0);
		if (offset != null && offset.hasEntry(0, 0, 0)) {
			x += offset.getDoubleValue("x_offset", 0, 0, 0);
			y += offset.getDoubleValue("y_offset", 0, 0, 0);
		}
		return new double[] {10.0 * x, 10.0 * y};
	}

	/** Whether the run has the ATOF position parameters: a gfit_position table with its row (0, 0, 0). */
	public boolean hasAtofPosition(int run) {
		IndexedTable pos = source.table(run, ATOF_POSITION);
		return pos != null && pos.hasEntry(0, 0, 0);
	}

	@Override
	public AtofPositionTable atofPosition(int run) {
		IndexedTable pos = hasAtofPosition(run) ? source.table(run, ATOF_POSITION) : null, barZ = source.table(run, ATOF_BAR_Z);
		double[] bz = new double[2 * 2 * AtofPositionTable.NBAR];      // bz_recal flat 2 x 60 x 2: [0, b, 0] offset, [1, b, 0] scale
		for (int b = 0; b < AtofPositionTable.NBAR; b++) {
			boolean row = barZ != null && barZ.hasEntry(b / 4, b % 4, 10);      // a missing row reads as scale 0
			bz[2 * b] = row ? barZ.getDoubleValue("offset", b / 4, b % 4, 10) : 0.0;
			bz[2 * AtofPositionTable.NBAR + 2 * b] = row ? barZ.getDoubleValue("scale", b / 4, b % 4, 10) : 1.0;
		}
		ToDoubleFunction<String> key = pos == null ? k -> k.startsWith("eta_") ? 0.0 : 1.0 : k -> pos.getDoubleValue(column(k), 0, 0, 0);
		return AtofPositionTable.fromKeys(key, bz).withForceW(AlertTier1.on());
	}

	/** column of gfit_position of a key of {@link AtofPositionTable#fromKeys}. */
	private static String column(String key) {
		if (key.equals("bz_off_wW")) return "bz_off";
		if (key.startsWith("t_deployed_entry_")) return "t_" + key.substring("t_deployed_entry_".length());
		return key;
	}
}
