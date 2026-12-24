package org.jlab.rec.atof.hit;

import org.jlab.geom.base.Detector;
import org.jlab.geom.detector.alert.ATOF.AlertTOFFactory;
import org.jlab.utils.groups.IndexedTable;
import org.junit.Test;
import static org.junit.Assert.*;

/**
 * Unit tests for the piecewise-linear wedge time walk and its use in the ATOF hit time.
 */
public class TimeWalkTest {

    private static final String TW_COLUMNS = "tw0:tw1:tw2:tw3:dtw0:dtw1:dtw2:dtw3:chi2ndf";

    /** node table: sector = layer = 0, nodes j = 0..n-1 of component c at ln ToT x[j] with walk y[j]. */
    private static IndexedTable nodeTable(int component, double[] x, double[] y) {
        IndexedTable t = new IndexedTable(4, TW_COLUMNS);
        for (int j = 0; j < x.length; j++) {
            t.addEntry(0, 0, component, j);
            t.setDoubleValue(Math.exp(x[j]), "tw0", 0, 0, component, j);
            t.setDoubleValue(y[j], "tw1", 0, 0, component, j);
            t.setDoubleValue(x[j], "tw2", 0, 0, component, j);
        }
        return t;
    }

    @Test
    public void oneRowPerChannelIsNoNodeTable() {
        IndexedTable t = new IndexedTable(4, TW_COLUMNS);
        for (int c = 0; c <= 10; c++) {
            t.addEntry(0, 0, c, 0);
            t.setDoubleValue(87.0, "tw0", 0, 0, c, 0);
            t.setDoubleValue(5.3, "tw1", 0, 0, c, 0);
        }
        assertNull(TimeWalk.fromTable(t));
        assertNull(TimeWalk.fromTable(null));
    }

    @Test
    public void interpolatesInLnTotAndClamps() {
        TimeWalk tw = TimeWalk.fromTable(nodeTable(3, new double[] {6.0, 7.0, 8.0}, new double[] {-0.6, 0.0, 0.4}));
        assertNotNull(tw);
        assertEquals(-0.3, tw.correction(3, (int) Math.round(Math.exp(6.5))), 2e-3);
        assertEquals(0.2, tw.correction(3, (int) Math.round(Math.exp(7.5))), 2e-3);
        // clamped to the end nodes, no extrapolation
        assertEquals(-0.6, tw.correction(3, 10), 0);
        assertEquals(0.4, tw.correction(3, 100000), 0);
        // no curve, non-positive ToT, or a component out of range: no walk
        assertEquals(0.0, tw.correction(4, 1000), 0);
        assertEquals(0.0, tw.correction(3, 0), 0);
        assertEquals(0.0, tw.correction(10, 1000), 0);
        assertEquals(0.0, tw.correction(-1, 1000), 0);
    }

    @Test
    public void interpolateNodes() {
        double[] x = {0.0, 1.0, 3.0};
        double[] y = {1.0, 2.0, 0.0};
        assertEquals(1.5, TimeWalk.interpolate(x, y, 0.5), 1e-12);
        assertEquals(1.0, TimeWalk.interpolate(x, y, 2.0), 1e-12);
        assertEquals(1.0, TimeWalk.interpolate(x, y, -5.0), 0);
        assertEquals(0.0, TimeWalk.interpolate(x, y, 9.0), 0);
    }

    @Test
    public void walkCorrectsWedgeTimesOnly() {
        Detector atof = new AlertTOFFactory().createDetectorCLAS(null);
        IndexedTable offsets = new IndexedTable(4, "t0:upstream_downstream:extra1:extra2");
        offsets.addEntry(2, 1, 5, 0);
        offsets.addEntry(2, 1, 10, 0);
        offsets.addEntry(2, 1, 10, 1);
        // a constant walk of 0.75 ns for every wedge component
        TimeWalk tw = new TimeWalk();
        for (int c = 0; c < 10; c++) tw.setCurve(c, new double[] {1.0, 2.0, 20.0}, new double[] {0.75, 0.75, 0.75});
        int tdc = 4000, tot = 2000;

        ATOFHit wedge = new ATOFHit(2, 1, 5, 0, tdc, tot, 90f, atof, offsets, 1);
        ATOFHit wedgeNull = new ATOFHit(2, 1, 5, 0, tdc, tot, 90f, atof, offsets, 1, null);
        ATOFHit wedgeWalk = new ATOFHit(2, 1, 5, 0, tdc, tot, 90f, atof, offsets, 1, tw);
        assertEquals("wedge", wedgeWalk.getType());
        assertEquals(wedge.getTime(), wedgeNull.getTime(), 0);
        assertEquals(wedge.getTime() - 0.75, wedgeWalk.getTime(), 1e-9);
        assertEquals(wedge.getEnergy(), wedgeWalk.getEnergy(), 0);

        ATOFHit bar = new ATOFHit(2, 1, 10, 0, tdc, tot, 90f, atof, offsets, 1);
        ATOFHit barWalk = new ATOFHit(2, 1, 10, 0, tdc, tot, 90f, atof, offsets, 1, tw);
        assertEquals(bar.getTime(), barWalk.getTime(), 0);
    }
}
