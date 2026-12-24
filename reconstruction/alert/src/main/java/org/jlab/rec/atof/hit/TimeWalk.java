package org.jlab.rec.atof.hit;

import java.util.logging.Logger;
import org.jlab.utils.groups.IndexedTable;

/**
 * Piecewise-linear wedge time walk W(ln ToT), one curve per wedge component (0..9).
 * Table layout of /calibration/alert/atof/time_walk in this form: sector = layer = 0, one row per (component, node j = order):
 * tw0 = ToT of the node, tw1 = W_j [ns], tw2 = ln(ToT_j). The curve is looked up by component only (sector and layer of
 * the hit are ignored; rows with another (sector, layer), e.g. zero padding up to the 720-row CCDB type, are not read).
 * The hit time is corrected as t - W(ToT). Linear interpolation in ln(ToT), clamped to the end values (no extrapolation).
 * A table with fewer than MIN_NODES nodes per curve (the one-row-per-channel layout) is not a node table and is ignored.
 */
public class TimeWalk {

    static final Logger LOGGER = Logger.getLogger(TimeWalk.class.getName());
    static final int MIN_NODES = 3, MAX_NODES = 64, NWEDGE = 10;

    private final double[][] lnTot = new double[NWEDGE][];
    private final double[][] w = new double[NWEDGE][];

    /** Builds the curves from the CCDB table; returns null if it holds no node table. */
    public static TimeWalk fromTable(IndexedTable table) {
        if (table == null) return null;
        TimeWalk tw = new TimeWalk();
        int curves = 0;
        for (int c = 0; c < NWEDGE; c++) {
            int n = 0;
            while (n < MAX_NODES && table.hasEntry(0, 0, c, n)) n++;
            if (n < MIN_NODES) continue;
            double[] x = new double[n], y = new double[n];
            for (int j = 0; j < n; j++) {
                x[j] = table.getDoubleValue("tw2", 0, 0, c, j);
                y[j] = table.getDoubleValue("tw1", 0, 0, c, j);
            }
            tw.setCurve(c, x, y);
            curves++;
        }
        if (curves == 0) {
            LOGGER.warning("ATOF time_walk holds no node table: wedge time walk off");
            return null;
        }
        return tw;
    }

    /** x must be increasing. */
    public void setCurve(int component, double[] x, double[] y) {
        lnTot[component] = x;
        w[component] = y;
    }

    /** Walk W in ns for a hit of a wedge component; 0 if there is no curve or ToT is not positive. */
    public double correction(int component, int tot) {
        if (tot <= 0 || component < 0 || component >= NWEDGE) return 0.;
        double[] x = lnTot[component];
        if (x == null) return 0.;
        return interpolate(x, w[component], Math.log(tot));
    }

    static double interpolate(double[] x, double[] y, double v) {
        int n = x.length;
        if (v <= x[0]) return y[0];
        if (v >= x[n - 1]) return y[n - 1];
        int lo = 0, hi = n - 1;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (x[mid] <= v) lo = mid; else hi = mid;
        }
        return y[lo] + (y[hi] - y[lo]) * (v - x[lo]) / (x[hi] - x[lo]);
    }
}
