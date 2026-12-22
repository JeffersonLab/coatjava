package org.jlab.rec.ahdc.Hit;

import static org.junit.Assert.*;

import java.io.File;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import org.jlab.analysis.physics.TestEvent;
import org.jlab.detector.base.DetectorType;
import org.jlab.geom.base.ConstantProvider;
import org.jlab.geom.detector.alert.AHDC.AlertDCFactory;
import org.jlab.io.base.DataBank;
import org.jlab.io.base.DataEvent;
import org.jlab.io.hipo.HipoDataEvent;
import org.jlab.rec.alert.AlertTier1;
import org.jlab.utils.groups.IndexedTable;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

public class HitReaderStageATest {

    // Tier-1 switch on for this class.
    @BeforeClass
    public static void tier1On() {
        AlertTier1.set(true);
    }

    @AfterClass
    public static void restoreTier1() {
        AlertTier1.set(false);
    }

    private static DataEvent emptyEventStub() {
        return (DataEvent) Proxy.newProxyInstance(
                DataEvent.class.getClassLoader(),
                new Class<?>[] { DataEvent.class },
                (proxy, method, args) -> {
                    if ("hasBank".equals(method.getName())) return false;
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    @Test
    public void testHitReaderHandlesMissingAdcBankWithoutCcdb() {
        HitReader reader = new HitReader(emptyEventStub(), null, false, null, null, null, null, null);
        assertNotNull(reader.get_AHDCHits());
        assertTrue(reader.get_AHDCHits().isEmpty());
        assertNull(reader.get_TrueAHDCHits());
    }

    private static final ConstantProvider ZERO_CP = new ConstantProvider() {
        @Override public boolean hasConstant(String name) { return false; }
        @Override public int length(String name) { return 0; }
        @Override public double getDouble(String name, int row) { return 0.0; }
        @Override public int getInteger(String name, int row) { return 0; }
    };

    /** Raw rows on wires 1..n of layer 11, {leading edge, time over threshold, pedestal, waveform type}; t0 = 100 and start time 50. */
    private static List<Hit> read(boolean simulation, double[][] rows) {
        String old = System.getProperty("CLAS12DIR");
        if (old == null) System.setProperty("CLAS12DIR", new File("../../etc/bankdefs/hipo4").isDirectory() ? "../../" : ".");
        HipoDataEvent event = TestEvent.get(DetectorType.ATOF);
        if (old == null) System.clearProperty("CLAS12DIR");
        event.removeBanks(event.getBankList());
        DataBank rec = event.createBank("REC::Event", 1);
        rec.setFloat("startTime", 0, 50f);
        event.appendBank(rec);
        DataBank adc = event.createBank("AHDC::adc", rows.length);
        IndexedTable cuts = new IndexedTable(3, "t_min/D:t_max/D:tot_min/D:tot_max/D:adc_min/D:adc_max/D:ped_min/D:ped_max/D");
        IndexedTable t0 = new IndexedTable(3, "t0/D"), tot = new IndexedTable(3, "totCorr/D"), gains = new IndexedTable(3, "gainCorr/D");
        IndexedTable t2d = new IndexedTable(3, "p1_int/D:p1_slope/D:p2_int/D:p2_slope/D:p3_int/D:p3_slope/D:t1_x0/D:t1_width/D:t2_x0/D:t2_width/D");
        for (int i = 0; i < rows.length; i++) {
            adc.setByte("sector", i, (byte) 1);
            adc.setByte("layer", i, (byte) 11);
            adc.setShort("component", i, (short) (i + 1));
            adc.setInt("ADC", i, 500);
            adc.setFloat("leadingEdgeTime", i, (float) rows[i][0]);
            adc.setFloat("timeOverThreshold", i, (float) rows[i][1]);
            adc.setFloat("ped", i, (float) rows[i][2]);
            adc.setShort("wfType", i, (short) rows[i][3]);
            cuts.addEntry(1, 11, i + 1);
            double[] c = {0, 150, 300, 800, 0, 10000, 0, 300}; // stricter than the tier-1 cuts in time, ToT and pedestal
            String[] n = {"t_min", "t_max", "tot_min", "tot_max", "adc_min", "adc_max", "ped_min", "ped_max"};
            for (int k = 0; k < c.length; k++) cuts.setDoubleValue(c[k], n[k], 1, 11, i + 1);
            t0.addEntry(1, 11, i + 1);
            t0.setDoubleValue(100.0, "t0", 1, 11, i + 1);
            t2d.addEntry(1, 11, i + 1);
            for (String k : new String[] {"p1_int", "p2_int", "p3_int"}) t2d.setDoubleValue(0.0, k, 1, 11, i + 1); // a new entry is not 0
            for (String k : new String[] {"p1_slope", "p2_slope", "p3_slope"}) t2d.setDoubleValue(0.01, k, 1, 11, i + 1);
            for (String k : new String[] {"t1", "t2"}) { // transitions far above the times used: doca = p1_slope * time
                t2d.setDoubleValue(1e4, k + "_x0", 1, 11, i + 1);
                t2d.setDoubleValue(1.0, k + "_width", 1, 11, i + 1);
            }
            tot.addEntry(1, 11, i + 1);
            tot.setDoubleValue(1.0, "totCorr", 1, 11, i + 1);
            gains.addEntry(1, 11, i + 1);
            gains.setDoubleValue(1.0, "gainCorr", 1, 11, i + 1);
        }
        event.appendBank(adc);
        return new HitReader(event, new AlertDCFactory().createDetectorCLAS(ZERO_CP), simulation, cuts, t0, t2d, tot, gains).get_AHDCHits();
    }

    private static List<Integer> wires(List<Hit> hits) {
        List<Integer> w = new ArrayList<>();
        for (Hit h : hits) w.add(h.getWireId());
        return w;
    }

    /** The extra t0 applies to data only: the simulation is digitised with the CCDB t0. */
    @Test
    public void extraT0IsForDataOnly() {
        double[][] row = {{250, 400, 200, 0}};
        Hit data = read(false, row).get(0), mc = read(true, row).get(0);
        assertEquals(250 - 100 - 18.5 - 50, data.getTime(), 1e-9);
        assertEquals(0.01 * data.getTime(), data.getDoca(), 1e-9);
        assertEquals(250 - 100, mc.getTime(), 1e-9); // no start time and no shift in simulation
        assertEquals(1.5, mc.getDoca(), 1e-9);
        AlertTier1.set(false);
        try {
            assertEquals(250 - 100 - 50, read(false, row).get(0).getTime(), 1e-9);
            assertEquals(250 - 100, read(true, row).get(0).getTime(), 1e-9);
        } finally {
            AlertTier1.set(true);
        }
    }

    /** Tier-1 cuts in data: calibrated time -60 to 240 ns, ToT from 225, pedestal up to 375 and waveform type 3 allowed. */
    @Test
    public void rawHitCutsOfTheTwoRegimes() {
        double t = 100 + 50 + 18.5;
        double[][] rows = {
            {t + 100, 400, 200, 0},                             // 1 inside all cuts
            {t - 59, 400, 200, 0}, {t - 61, 400, 200, 0},       // 2, 3 lower time edge
            {t + 239, 400, 200, 0}, {t + 241, 400, 200, 0},     // 4, 5 upper time edge
            {t + 100, 226, 200, 0}, {t + 100, 224, 200, 0},     // 6, 7 ToT
            {t + 100, 400, 374, 0}, {t + 100, 400, 376, 0},     // 8, 9 pedestal
            {t + 100, 400, 200, 3}, {t + 100, 400, 200, 4},     // 10, 11 waveform type
        };
        assertEquals(List.of(1, 2, 4, 6, 8, 10), wires(read(false, rows)));
        AlertTier1.set(false);
        try {
            assertEquals("cuts of the table", List.of(1), wires(read(false, rows)));
        } finally {
            AlertTier1.set(true);
        }
        assertEquals("no cuts in simulation", rows.length, read(true, rows).size());
    }
}
