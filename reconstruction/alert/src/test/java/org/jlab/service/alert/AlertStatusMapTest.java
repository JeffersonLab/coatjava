package org.jlab.service.alert;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.jlab.analysis.physics.TestEvent;
import org.jlab.detector.base.DetectorType;
import org.jlab.geom.base.ConstantProvider;
import org.jlab.geom.detector.alert.AHDC.AlertDCDetector;
import org.jlab.geom.detector.alert.AHDC.AlertDCFactory;
import org.jlab.io.base.DataBank;
import org.jlab.io.base.DataEvent;
import org.jlab.io.hipo.HipoDataEvent;
import org.jlab.rec.ahdc.Hit.Hit;
import org.jlab.rec.ahdc.Hit.HitReader;
import org.jlab.service.ahdc.AHDCEngine;
import org.jlab.utils.groups.IndexedTable;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import static org.junit.Assert.*;

/**
 * Tests for guarded CCDB /calibration/alert/ahdc/status loading and non-zero status hit filtering.
 */
public class AlertStatusMapTest {

    private static String previousClas12Dir;

    @BeforeClass
    public static void setResourcePath() {
        previousClas12Dir = System.getProperty("CLAS12DIR");
        if (previousClas12Dir == null) {
            if (new File("../../etc/bankdefs/hipo4").isDirectory()) {
                System.setProperty("CLAS12DIR", "../../");
            } else if (new File("etc/bankdefs/hipo4").isDirectory()) {
                System.setProperty("CLAS12DIR", ".");
            }
        }
    }

    @AfterClass
    public static void restoreResourcePath() {
        if (previousClas12Dir == null) {
            System.clearProperty("CLAS12DIR");
        } else {
            System.setProperty("CLAS12DIR", previousClas12Dir);
        }
    }

    private static DataEvent emptyEvent() {
        HipoDataEvent ev = TestEvent.get(DetectorType.ATOF);
        ev.removeBanks(ev.getBankList());
        return ev;
    }

    private static final ConstantProvider ZERO_CP = new ConstantProvider() {
        @Override public boolean hasConstant(String name) { return false; }
        @Override public int length(String name) { return 0; }
        @Override public double getDouble(String name, int row) { return 0.0; }
        @Override public int getInteger(String name, int row) { return 0; }
    };

    private static AlertDCDetector createZeroAlignedAHDCDetector() {
        return new AlertDCFactory().createDetectorCLAS(ZERO_CP);
    }

    private static DataEvent buildSyntheticAdcEvent(int run, int[][] hits) {
        DataEvent event = emptyEvent();
        if (run > 0) {
            DataBank runCfg = event.createBank("RUN::config", 1);
            runCfg.setInt("run", 0, run);
            event.appendBank(runCfg);
        }
        DataBank adc = event.createBank("AHDC::adc", hits.length);
        for (int i = 0; i < hits.length; i++) {
            adc.setByte("sector", i, (byte) hits[i][0]);
            adc.setByte("layer", i, (byte) hits[i][1]);
            adc.setShort("component", i, (short) hits[i][2]);
            adc.setByte("order", i, (byte) 0);
            adc.setInt("ADC", i, 500);
            adc.setFloat("time", i, 300.0f);
            adc.setFloat("ped", i, 200.0f);
            adc.setShort("windex", i, (short) i);
            adc.setInt("integral", i, 1000);
            adc.setFloat("leadingEdgeTime", i, 300.0f);
            adc.setFloat("timeOverThreshold", i, 450.0f);
            adc.setFloat("constantFractionTime", i, 300.0f);
            adc.setShort("wfType", i, (short) 0);
        }
        event.appendBank(adc);
        return event;
    }

    private static void addCalibrationWire(
            int sector, int layer, int wire,
            IndexedTable rawHitCuts, IndexedTable timeOffsets,
            IndexedTable t2d, IndexedTable tot, IndexedTable gains) {
        rawHitCuts.addEntry(sector, layer, wire);
        rawHitCuts.setDoubleValue(0.0, "t_min", sector, layer, wire);
        rawHitCuts.setDoubleValue(500.0, "t_max", sector, layer, wire);
        rawHitCuts.setDoubleValue(100.0, "tot_min", sector, layer, wire);
        rawHitCuts.setDoubleValue(800.0, "tot_max", sector, layer, wire);
        rawHitCuts.setDoubleValue(0.0, "adc_min", sector, layer, wire);
        rawHitCuts.setDoubleValue(10000.0, "adc_max", sector, layer, wire);
        rawHitCuts.setDoubleValue(0.0, "ped_min", sector, layer, wire);
        rawHitCuts.setDoubleValue(500.0, "ped_max", sector, layer, wire);

        timeOffsets.addEntry(sector, layer, wire);
        timeOffsets.setDoubleValue(100.0, "t0", sector, layer, wire);

        t2d.addEntry(sector, layer, wire);
        t2d.setDoubleValue(0.0, "p1_int", sector, layer, wire);
        t2d.setDoubleValue(0.01, "p1_slope", sector, layer, wire);
        t2d.setDoubleValue(0.0, "p2_int", sector, layer, wire);
        t2d.setDoubleValue(0.01, "p2_slope", sector, layer, wire);
        t2d.setDoubleValue(0.0, "p3_int", sector, layer, wire);
        t2d.setDoubleValue(0.01, "p3_slope", sector, layer, wire);
        t2d.setDoubleValue(100.0, "t1_x0", sector, layer, wire);
        t2d.setDoubleValue(10.0, "t1_width", sector, layer, wire);
        t2d.setDoubleValue(200.0, "t2_x0", sector, layer, wire);
        t2d.setDoubleValue(10.0, "t2_width", sector, layer, wire);

        tot.addEntry(sector, layer, wire);
        tot.setDoubleValue(1.0, "totCorr", sector, layer, wire);

        gains.addEntry(sector, layer, wire);
        gains.setDoubleValue(1.0, "gainCorr", sector, layer, wire);
    }

    @Test
    public void hitReaderFiltersStatusesAndKeepsOnlyZeroAndMissingAndNullTable() {
        AlertDCDetector detector = createZeroAlignedAHDCDetector();

        IndexedTable rawHitCuts = new IndexedTable(3,
                "t_min/D:t_max/D:tot_min/D:tot_max/D:adc_min/D:adc_max/D:ped_min/D:ped_max/D");
        IndexedTable timeOffsets = new IndexedTable(3, "t0/D");
        IndexedTable t2d = new IndexedTable(3,
                "p1_int/D:p1_slope/D:p2_int/D:p2_slope/D:p3_int/D:p3_slope/D:t1_x0/D:t1_width/D:t2_x0/D:t2_width/D");
        IndexedTable tot = new IndexedTable(3, "totCorr/D");
        IndexedTable gains = new IndexedTable(3, "gainCorr/D");

        for (int wire = 1; wire <= 7; wire++) {
            addCalibrationWire(1, 11, wire, rawHitCuts, timeOffsets, t2d, tot, gains);
        }

        IndexedTable statusTable = new IndexedTable(3, "status/I");
        int[] statuses = {0, 1, 2, 3, 4, 5};
        for (int i = 0; i < statuses.length; i++) {
            int wire = i + 1;
            statusTable.addEntry(1, 11, wire);
            statusTable.setIntValue(statuses[i], "status", 1, 11, wire);
        }
        // Wire 8 has status=1 and intentionally NO entry in calibration/T2D tables,
        // verifying status filtering executes before calibration and T2D lookups.
        statusTable.addEntry(1, 11, 8);
        statusTable.setIntValue(1, "status", 1, 11, 8);

        int[][] hitsWithWire8 = {
                {1, 11, 1}, {1, 11, 2}, {1, 11, 3}, {1, 11, 4},
                {1, 11, 5}, {1, 11, 6}, {1, 11, 7}, {1, 11, 8}
        };
        DataEvent event = buildSyntheticAdcEvent(11, hitsWithWire8);

        HitReader filtered = new HitReader(event, detector, false,
                rawHitCuts, timeOffsets, t2d, tot, gains, statusTable);
        List<Integer> keptWires = new ArrayList<>();
        for (Hit h : filtered.get_AHDCHits()) {
            keptWires.add(h.getWireId());
        }
        assertEquals(Arrays.asList(1, 7), keptWires);

        int[][] calibratedHits = {
                {1, 11, 1}, {1, 11, 2}, {1, 11, 3}, {1, 11, 4},
                {1, 11, 5}, {1, 11, 6}, {1, 11, 7}
        };
        DataEvent eventNoWire8 = buildSyntheticAdcEvent(11, calibratedHits);

        HitReader nullTableReader = new HitReader(eventNoWire8, detector, false,
                rawHitCuts, timeOffsets, t2d, tot, gains, null);
        assertEquals(7, nullTableReader.get_AHDCHits().size());

        HitReader eightArgReader = new HitReader(eventNoWire8, detector, false,
                rawHitCuts, timeOffsets, t2d, tot, gains);
        assertEquals(7, eightArgReader.get_AHDCHits().size());
    }

    private static AHDCEngine engineWithKey(String value) {
        return new AHDCEngine() {
            @Override
            public String getEngineConfigString(String key, String def) {
                return "useStatusTable".equals(key) && value != null ? value : def;
            }
        };
    }

    /** Masking is opt-in: it is off without the YAML key, so no status table is requested. */
    @Test
    public void statusMaskingIsOffByDefault() {
        assertFalse(AHDCEngine.useStatusTable(engineWithKey(null)));
        assertFalse(AHDCEngine.useStatusTable(engineWithKey("false")));
        assertTrue(AHDCEngine.useStatusTable(engineWithKey("true")));
    }
}
