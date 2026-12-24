package org.jlab.analysis.eventmerger;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import org.jlab.detector.base.DetectorType;
import org.jlab.detector.pulse.ModeAHDC;
import org.jlab.io.base.DataBank;
import org.jlab.io.base.DataEvent;
import org.jlab.io.hipo.HipoDataBank;
import org.jlab.io.hipo.HipoDataEvent;
import org.jlab.io.hipo.HipoDataSource;
import org.jlab.io.hipo.HipoDataSync;
import org.jlab.jnp.hipo4.data.Bank;
import org.jlab.jnp.hipo4.data.Event;
import org.jlab.jnp.hipo4.data.Schema;
import org.jlab.jnp.hipo4.data.SchemaFactory;
import org.junit.BeforeClass;
import org.junit.Test;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Tests of the ALERT (AHDC::wf, ATOF::tdc) background merging on synthetic banks
 */
public class AlertMergerTest {

    private static final String[] ORDERS = {"NOMINAL","BGADDED_NOMINAL","BGREMOVED","BGREMOVED_BG"};
    private static final int NS = ADCTDCMerger.WF.NSAMPLES;

    private static SchemaFactory schema;

    @BeforeClass
    public static void loadSchema() {
        File dir = new File(System.getProperty("user.dir")).getAbsoluteFile();
        while(dir!=null && !new File(dir, "etc/bankdefs/hipo4").isDirectory()) dir = dir.getParentFile();
        assertNotNull("etc/bankdefs/hipo4 not found above " + System.getProperty("user.dir"), dir);
        schema = new SchemaFactory();
        schema.initFromDirectory(new File(dir, "etc/bankdefs/hipo4").getPath());
    }

    // ---------------------------------------------------------------- helpers

    private static DataEvent newEvent() {
        return newEvent(1);
    }

    private static DataEvent newEvent(int number) {
        DataEvent event = new HipoDataEvent(new Event(1<<20), schema);
        DataBank run = event.createBank("RUN::config", 1);
        run.setInt("run", 0, 11);
        run.setInt("event", 0, number);
        event.appendBank(run);
        return event;
    }

    private static int[] flat(int ped) {
        int[] s = new int[NS];
        Arrays.fill(s, ped);
        return s;
    }

    private static void appendWF(DataEvent event, int[][] chan, long[] ts, int[] time, int[][] samples) {
        DataBank b = event.createBank("AHDC::wf", chan.length);
        for(int r=0; r<chan.length; r++) {
            b.setByte("sector",     r, (byte) chan[r][0]);
            b.setByte("layer",      r, (byte) chan[r][1]);
            b.setShort("component", r, (short) chan[r][2]);
            b.setByte("order",      r, (byte) chan[r][3]);
            b.setLong("timestamp",  r, ts[r]);
            for(int i=0; i<NS; i++) b.setShort("s"+(i+1), r, (short) samples[r][i]);
            b.setInt("time",        r, time[r]);
        }
        event.appendBank(b);
    }

    // rows: {sector, layer, component, order, TDC, ToT, trigger}, timestamp = 1000*row + 7
    private static void appendATOF(DataEvent event, int[][] rows) {
        DataBank b = event.createBank("ATOF::tdc", rows.length);
        for(int r=0; r<rows.length; r++) {
            b.setByte("sector",     r, (byte) rows[r][0]);
            b.setByte("layer",      r, (byte) rows[r][1]);
            b.setShort("component", r, (short) rows[r][2]);
            b.setByte("order",      r, (byte) rows[r][3]);
            b.setInt("TDC",         r, rows[r][4]);
            b.setInt("ToT",         r, rows[r][5]);
            b.setLong("timestamp",  r, 1000L*r + 7);
            b.setInt("trigger",     r, rows[r][6]);
        }
        event.appendBank(b);
    }

    private static EventMerger merger(boolean suppress, boolean order, String... dets) {
        return new EventMerger(dets, schema, ORDERS, suppress, order);
    }

    private static void assertSameRow(Bank a, int ra, Bank b, int rb) {
        Schema s = a.getSchema();
        for(int e=0; e<s.getElements(); e++) {
            String name = s.getElementName(e);
            if(s.getType(e)==8)
                assertEquals(name + " row " + ra, a.getLong(name, ra), b.getLong(name, rb));
            else
                assertEquals(name + " row " + ra, a.getValue(name, ra), b.getValue(name, rb), 0.0);
        }
    }

    private static void assertSameBank(DataBank expected, DataBank actual) {
        assertNotNull(actual);
        Bank a = ((HipoDataBank) expected).getBank();
        Bank b = ((HipoDataBank) actual).getBank();
        assertEquals(a.getRows(), b.getRows());
        for(int r=0; r<a.getRows(); r++) assertSameRow(a, r, b, r);
    }

    private static int[][] mcSamples() {
        int[][] s = new int[3][];
        for(int r=0; r<3; r++) {
            s[r] = flat(100 + r);
            s[r][1] = 99 + r; s[r][2] = 101 + r;
            for(int i=8; i<16; i++) s[r][i] += 600 - 40*Math.abs(i-11) + 10*r;
        }
        return s;
    }

    private static final int[][] MC_CHAN = {{1,11,5,0},{1,21,7,0},{1,11,6,0}};
    private static final long[]  MC_TS   = {0x12345L, 0x22342L, 0x32340L};
    private static final int[]   MC_TIME = {0, 0, 1};

    private static ADCTDCMerger.WF readWF(DataEvent event, int row) {
        ADCTDCMerger m = new ADCTDCMerger(new EventMergerConstants(), event, Arrays.asList(event));
        ADCTDCMerger.WF wf = m.new WF(DetectorType.AHDC);
        wf.readFromBank(event.getBank("AHDC::wf"), row);
        return wf;
    }

    // ---------------------------------------------------------------- tests
    /** MC + bg event without ALERT banks -> AHDC::wf and ATOF::tdc unchanged */
    @Test
    public void identityEmptyBackground() {
        DataEvent mc = newEvent();
        appendWF(mc, MC_CHAN, MC_TS, MC_TIME, mcSamples());
        appendATOF(mc, new int[][]{{1,0,10,0,1000,500,3},{1,0,10,1,1100,40000,3},{1,0,10,0,1300,200,3},{2,3,4,0,900,700,3}});
        DataBank wf0  = mc.getBank("AHDC::wf");
        DataBank tdc0 = mc.getBank("ATOF::tdc");

        EventMerger merger = merger(false, true, "AHDC", "ATOF");
        merger.setTimeShift(DetectorType.AHDC, -150);
        merger.setTimeShift(DetectorType.ATOF, 400);
        merger.mergeEvents(mc, Arrays.asList(newEvent(), newEvent()));

        assertSameBank(wf0,  mc.getBank("AHDC::wf"));
        assertSameBank(tdc0, mc.getBank("ATOF::tdc"));
    }

    /** "ALL" does not select ALERT detectors: ALERT banks are not merged */
    @Test
    public void allDoesNotMergeAlert() {
        DataEvent mc = newEvent();
        appendWF(mc, MC_CHAN, MC_TS, MC_TIME, mcSamples());
        appendATOF(mc, new int[][]{{1,0,10,0,1000,500,3}});
        DataBank wf0  = mc.getBank("AHDC::wf");
        DataBank tdc0 = mc.getBank("ATOF::tdc");

        DataEvent bg = newEvent();
        appendWF(bg, new int[][]{{1,11,5,0},{2,11,9,0}}, new long[]{0,0}, new int[]{0,0}, new int[][]{flat(300), flat(300)});
        appendATOF(bg, new int[][]{{1,0,10,0,2000,300,1}});

        merger(true, true, "ALL").mergeEvents(mc, Arrays.asList(bg, newEvent()));

        assertSameBank(wf0,  mc.getBank("AHDC::wf"));
        assertSameBank(tdc0, mc.getBank("ATOF::tdc"));
    }

    /** bg row on a channel without MC row -> appended after MC rows, shifted by delta */
    @Test
    public void backgroundOnlyChannel() {
        DataEvent mc = newEvent();
        appendWF(mc, MC_CHAN, MC_TS, MC_TIME, mcSamples());
        DataBank wf0 = mc.getBank("AHDC::wf");

        int[] bgs = flat(280);
        bgs[12] = 900;
        long bgTs = 0xABC8L | 3;    // phase 3
        DataEvent bg = newEvent();
        appendWF(bg, new int[][]{{1,31,2,0}}, new long[]{bgTs}, new int[]{2}, new int[][]{bgs});

        EventMerger merger = merger(false, true, "AHDC");
        merger.setTimeShift(DetectorType.AHDC, -150);
        merger.mergeEvents(mc, Arrays.asList(bg, newEvent()));

        DataBank out = mc.getBank("AHDC::wf");
        assertEquals(4, out.rows());
        Bank a = ((HipoDataBank) wf0).getBank();
        Bank b = ((HipoDataBank) out).getBank();
        for(int r=0; r<3; r++) assertSameRow(a, r, b, r);
        // 3*8 - 150 = -126 ns = -3 samples + 18 ns -> phase round(18/8) = 2
        assertEquals(31, out.getByte("layer", 3));
        assertEquals(10, out.getByte("order", 3));  // labeled BGADDED_NOMINAL
        assertEquals(2 - 3, out.getInt("time", 3));
        assertEquals(0xABC8L | 2, out.getLong("timestamp", 3));
        for(int i=0; i<NS; i++) assertEquals(bgs[i], out.getShort("s"+(i+1), 3));
    }

    /** -t is honoured for AHDC: without BGADDED_NOMINAL the background-only row is not written */
    @Test
    public void selectedOrdersApplyToAhdc() {
        DataEvent mc = newEvent();
        appendWF(mc, MC_CHAN, MC_TS, MC_TIME, mcSamples());
        DataEvent bg = newEvent();
        appendWF(bg, new int[][]{{1,31,2,0}}, new long[]{0L}, new int[]{0}, new int[][]{flat(280)});

        new EventMerger(new String[]{"AHDC"}, schema, new String[]{"NOMINAL"}, false, true)
            .mergeEvents(mc, Arrays.asList(bg, newEvent()));

        assertEquals(3, mc.getBank("AHDC::wf").rows());
    }

    /** time shift: whole samples to time, remainder to the 8 ns phase, 48 ns carry, residual <= 4 ns */
    @Test
    public void shiftCarryAndResidual() {
        for(int phase=0; phase<8; phase++) {
            for(int delta=-300; delta<=300; delta++) {
                DataEvent ev = newEvent();
                long ts = 0x7F0L | phase;
                appendWF(ev, new int[][]{{1,11,1,0}}, new long[]{ts}, new int[]{5}, new int[][]{flat(100)});
                ADCTDCMerger.WF wf = readWF(ev, 0);
                wf.shift(delta);
                int newPhase = (int) (wf.getTimestamp() & 7);
                assertTrue(newPhase>=0 && newPhase<6);
                assertEquals(0x7F0L, wf.getTimestamp() & ~7L);
                double moved = (wf.getTime()-5)*48.0 + (newPhase-phase)*8.0;
                assertTrue("phase " + phase + " delta " + delta + " moved " + moved, Math.abs(moved-delta)<=4.0);
            }
        }
        // explicit carry: phase 5 + 6 ns = 46 ns -> phase 6 -> next sample, phase 0
        DataEvent ev = newEvent();
        appendWF(ev, new int[][]{{1,11,1,0}}, new long[]{5}, new int[]{0}, new int[][]{flat(100)});
        ADCTDCMerger.WF wf = readWF(ev, 0);
        wf.shift(6);
        assertEquals(1, wf.getTime());
        assertEquals(0, wf.getTimestamp());
    }

    /** MC window kept, s_out = s_mc - ped_mc + s_bg[i+k], clipped */
    @Test
    public void sharedChannelSum() {
        int[] mcs = flat(100);
        mcs[0] = 99; mcs[1] = 101; mcs[2] = 101; mcs[3] = 102;       // ped_mc = 100.75
        for(int i=8; i<16; i++) mcs[i] = 100 + 500 - 50*Math.abs(i-11);
        mcs[10] = 4000;                                               // + bg -> above 4095
        mcs[20] = 40;                                                 // with bg[21] = 20 -> below 0
        int[] bgs = new int[NS];
        for(int j=0; j<NS; j++) bgs[j] = 300 + (j%5);
        bgs[21] = 20;
        long mcTs = 0x1000L | 2, bgTs = 0x2000L | 2;

        DataEvent mc = newEvent();
        appendWF(mc, new int[][]{{1,11,5,0}}, new long[]{mcTs}, new int[]{0}, new int[][]{mcs});
        DataEvent bg = newEvent();
        appendWF(bg, new int[][]{{1,11,5,0}}, new long[]{bgTs}, new int[]{1}, new int[][]{bgs});

        // dt = (0-1)*48 + (2-2)*8 + 96 = 48 ns -> k = 1
        double delta = -96;
        assertEquals(1, readWF(mc, 0).sampleOffset(readWF(bg, 0), delta));
        assertEquals(1, readWF(mc, 0).sampleOffset(readWF(bg, 0), -100));   // 52 ns
        assertEquals(2, readWF(mc, 0).sampleOffset(readWF(bg, 0), -130));   // 82 ns
        assertEquals(0, readWF(mc, 0).sampleOffset(readWF(bg, 0), -60));    // 12 ns

        EventMerger merger = merger(false, true, "AHDC");
        merger.setTimeShift(DetectorType.AHDC, delta);
        merger.mergeEvents(mc, Arrays.asList(bg, newEvent()));

        DataBank out = mc.getBank("AHDC::wf");
        assertEquals(1, out.rows());
        assertEquals(0, out.getInt("time", 0));
        assertEquals(mcTs, out.getLong("timestamp", 0));
        double pedMc = 100.75;
        for(int i=0; i<NS; i++) {
            double b = bgs[Math.min(i+1, NS-1)];
            long expected = Math.max(0, Math.min(4095, Math.round(mcs[i] - pedMc + b)));
            assertEquals("sample " + i, expected, out.getShort("s"+(i+1), 0));
        }
        assertEquals(4095, out.getShort("s11", 0));
        assertEquals(0, out.getShort("s21", 0));
    }

    /** after merge and AHDC pulse extraction, MC rows keep their AHDC::adc row */
    @Test
    public void hitnPreserved() {
        DataEvent mc = newEvent();
        appendWF(mc, MC_CHAN, MC_TS, MC_TIME, mcSamples());
        DataEvent ref = newEvent();
        appendWF(ref, MC_CHAN, MC_TS, MC_TIME, mcSamples());
        new ModeAHDC().update(NS, null, ref, "AHDC::wf", "AHDC::adc");
        DataBank adc0 = ref.getBank("AHDC::adc");
        assertEquals(3, adc0.rows());

        DataEvent bg = newEvent();
        appendWF(bg, new int[][]{{2,41,3,0},{1,21,7,0},{3,51,8,0}}, new long[]{1,2,3}, new int[]{0,0,0},
                 new int[][]{flat(300), flat(310), flat(320)});
        EventMerger merger = merger(false, true, "AHDC");
        merger.setTimeShift(DetectorType.AHDC, -24);
        merger.mergeEvents(mc, Arrays.asList(bg, newEvent()));
        new ModeAHDC().update(NS, null, mc, "AHDC::wf", "AHDC::adc");

        DataBank adc = mc.getBank("AHDC::adc");
        assertEquals(5, adc.rows());
        for(int r=0; r<3; r++) {
            assertEquals(adc0.getByte("sector", r),     adc.getByte("sector", r));
            assertEquals(adc0.getByte("layer", r),      adc.getByte("layer", r));
            assertEquals(adc0.getShort("component", r), adc.getShort("component", r));
        }
        assertEquals(41, adc.getByte("layer", 3));
        assertEquals(51, adc.getByte("layer", 4));
        // the pulse extraction carries the labeled order of the merged rows
        for(int r=0; r<3; r++) assertEquals(0, adc.getByte("order", r));
        assertEquals(10, adc.getByte("order", 3));
        assertEquals(10, adc.getByte("order", 4));
    }

    /** every hit kept with -s 0, ToT/timestamp/trigger copied, bg TDC shifted, multi-hit order */
    @Test
    public void atofMultiHit() {
        int[][] mcRows = {{1,0,10,0,1000,500,3},{1,0,10,1,1050,600,3}};
        int[][] bgRows = {{1,0,10,0,1500,40000,5},{4,2,3,0,800,250,5},{1,0,10,0,700,350,5}};
        int shift = 400;

        // preserved order: MC rows first, then bg rows in input order
        DataEvent mc = newEvent();
        appendATOF(mc, mcRows);
        DataEvent bg = newEvent();
        appendATOF(bg, bgRows);
        EventMerger merger = merger(false, true, "ATOF");
        merger.setTimeShift(DetectorType.ATOF, shift);
        merger.mergeEvents(mc, Arrays.asList(bg, newEvent()));
        DataBank out = mc.getBank("ATOF::tdc");
        assertEquals(5, out.rows());
        for(int r=0; r<5; r++) {
            boolean isBg = r>=2;
            int[] in = isBg ? bgRows[r-2] : mcRows[r];
            int inRow = isBg ? r-2 : r;
            assertEquals(in[0], out.getByte("sector", r));
            assertEquals(in[1], out.getByte("layer", r));
            assertEquals(in[2], out.getShort("component", r));
            assertEquals(in[3], out.getByte("order", r));
            assertEquals(in[4] + (isBg ? shift : 0), out.getInt("TDC", r));
            assertEquals(in[5], out.getInt("ToT", r));
            assertEquals(1000L*inRow + 7, out.getLong("timestamp", r));
            assertEquals(in[6], out.getInt("trigger", r));
        }

        // sorted order (-l 0): by sector, layer, component, order, TDC
        mc = newEvent();
        appendATOF(mc, mcRows);
        bg = newEvent();
        appendATOF(bg, bgRows);
        merger = merger(false, false, "ATOF");
        merger.setTimeShift(DetectorType.ATOF, shift);
        merger.mergeEvents(mc, Arrays.asList(bg, newEvent()));
        out = mc.getBank("ATOF::tdc");
        assertEquals(5, out.rows());
        int[][] expected = {{1,10,0,1000},{1,10,0,1100},{1,10,0,1900},{1,10,1,1050},{4,3,0,1200}};
        for(int r=0; r<5; r++) {
            assertEquals(expected[r][0], out.getByte("sector", r));
            assertEquals(expected[r][1], out.getShort("component", r));
            assertEquals(expected[r][2], out.getByte("order", r));
            assertEquals(expected[r][3], out.getInt("TDC", r));
        }

        // the double-hit suppression flag does not apply to ATOF: all hits are kept
        mc = newEvent();
        appendATOF(mc, mcRows);
        bg = newEvent();
        appendATOF(bg, bgRows);
        merger(true, true, "ATOF").mergeEvents(mc, Arrays.asList(bg, newEvent()));
        out = mc.getBank("ATOF::tdc");
        assertEquals(5, out.rows());
    }

    /** with 2 bg events per slice the extra bg waveform adds (s_bg - ped_bg) on MC+BG and BG+BG channels, MC rows first */
    @Test
    public void multiBackgroundTailSuperposition() {
        int[] mcS = flat(302);
        mcS[9] = 900; mcS[10] = 1100; // MC signal row on (1,11,5,0), nSig = 30
        DataEvent mc = newEvent();
        appendWF(mc, new int[][]{{1,11,5,0},{1,21,7,0}}, new long[]{0L, 0L}, new int[]{0, 0},
                 new int[][]{mcS, flat(302)});

        // bg1 hits MC ch (1,11,5,0) with tail +80.. at [6..9], and new ch (1,31,9,0) with tail +100.. at [6..9]
        int[] b1mc = flat(267); for (int i = 6; i < 10; i++) b1mc[i] += 80 - 15 * (i - 6);
        int[] b1bg = flat(267); for (int i = 6; i < 10; i++) b1bg[i] += 100 - 20 * (i - 6);
        DataEvent bg1 = newEvent();
        appendWF(bg1, new int[][]{{1,11,5,0},{1,31,9,0}}, new long[]{0L, 0L}, new int[]{0, 0},
                 new int[][]{b1mc, b1bg});

        // bg2 hits BOTH channels again: +50.. tail on (1,11,5,0) and +60.. tail on (1,31,9,0)
        int[] b2mc = flat(267); for (int i = 6; i < 10; i++) b2mc[i] += 50 - 10 * (i - 6);
        int[] b2bg = flat(267); for (int i = 6; i < 10; i++) b2bg[i] += 60 - 10 * (i - 6);
        DataEvent bg2 = newEvent();
        appendWF(bg2, new int[][]{{1,11,5,0},{1,31,9,0}}, new long[]{0L, 0L}, new int[]{0, 0},
                 new int[][]{b2mc, b2bg});

        // scale 2: two background events per slice
        merger(false, true, "AHDC").mergeEvents(mc, Arrays.asList(bg1, bg2, newEvent(), newEvent()));

        DataBank out = mc.getBank("AHDC::wf");
        // 2 MC rows (indices 0,1 unchanged) + 1 shared BG row (index 2, merged once)
        assertEquals(3, out.rows());
        assertEquals(11, out.getByte("layer", 0));
        assertEquals(5,  out.getShort("component", 0));
        assertEquals(21, out.getByte("layer", 1));
        assertEquals(7,  out.getShort("component", 1));
        assertEquals(31, out.getByte("layer", 2));
        assertEquals(9,  out.getShort("component", 2));

        // On MC row 0: s7 = mcS[6]-302 + b1mc[6] + (b2mc[6] - 267) = 267 + 80 + 50 = 397
        assertEquals(397, out.getShort("s7", 0));
        assertEquals(267, out.getShort("s5", 0)); // quiet sample keeps a single baseline
        assertEquals(1100 - 302 + 267, out.getShort("s11", 0)); // MC peak preserved

        // On BG-only row 2: s7 = b1bg[6] + (b2bg[6] - 267) = 267 + 100 + 60 = 427
        assertEquals(427, out.getShort("s7", 2));
        assertEquals(267, out.getShort("s5", 2));
    }

    /** valid ATOF::tdc (>0 pre-shift) shifted <= 0 survives; INT_MIN and pre-shift <=0 drop */
    @Test
    public void atofNegativeShiftedTdcSurvives() {
        DataEvent mc = newEvent();
        appendATOF(mc, new int[][]{{1,0,10,0,6000,500,3},{1,0,10,1,Integer.MIN_VALUE,0,3}});

        DataEvent bg1 = newEvent();
        appendATOF(bg1, new int[][]{{2,1,5,0,2000,800,5},{3,2,1,0,12000,900,5},{5,1,3,0,-5,100,5}}); // -5 pre-shift invalid

        EventMerger merger = merger(false, true, "ATOF");
        merger.setTimeShift(DetectorType.ATOF, -5878);
        merger.mergeEvents(mc, Arrays.asList(bg1, newEvent()));

        DataBank out = mc.getBank("ATOF::tdc");
        // MC row 0 (6000) + bg rows (2000-5878=-3878, 12000-5878=6122) = 3 rows
        assertEquals(3, out.rows());
        assertEquals(6000,  out.getInt("TDC", 0));
        assertEquals(-3878, out.getInt("TDC", 1));
        assertEquals(6122,  out.getInt("TDC", 2));
    }

    /** storedSamples handles padded trailing zeros (< 30 samples) cleanly across addBackground and addBackgroundTail */
    @Test
    public void sharedChannelStoredSamples() {
        int[] mcS = new int[NS]; // nSig = 25 (last 5 trailing zeros)
        Arrays.fill(mcS, 0, 25, 302);
        mcS[8] = 800;

        DataEvent mc = newEvent();
        appendWF(mc, new int[][]{{1,11,5,0}}, new long[]{0L}, new int[]{0}, new int[][]{mcS});

        int[] bg1S = new int[NS]; // nBg1 = 22 (last 8 trailing zeros), pulse +40 at [12..15] (beyond NPED=4)
        Arrays.fill(bg1S, 0, 22, 267);
        for (int i = 12; i < 16; i++) bg1S[i] += 40;
        DataEvent bg1 = newEvent();
        appendWF(bg1, new int[][]{{1,11,5,0}}, new long[]{0L}, new int[]{0}, new int[][]{bg1S});

        int[] bg2S = new int[NS]; // nBg2 = 20 (last 10 trailing zeros), pulse +25 at [12..15]
        Arrays.fill(bg2S, 0, 20, 267);
        for (int i = 12; i < 16; i++) bg2S[i] += 25;
        DataEvent bg2 = newEvent();
        appendWF(bg2, new int[][]{{1,11,5,0}}, new long[]{0L}, new int[]{0}, new int[][]{bg2S});

        EventMerger merger = merger(false, true, "AHDC");
        merger.mergeEvents(mc, Arrays.asList(bg1, bg2, newEvent(), newEvent()));

        DataBank out = mc.getBank("AHDC::wf");
        assertEquals(1, out.rows());
        assertEquals(267 + 40 + 25, out.getShort("s13", 0));
        assertEquals(800 - 302 + 267, out.getShort("s9", 0));
        // Samples 21..25 (1-based) exceed nBg1/nBg2 but are <= nSig: must hold the last bg sample 267 (no negative dip)
        assertEquals(267, out.getShort("s24", 0));
        // Samples 26..30 (1-based) exceed nSig=25: trailing padded zeros remain untouched at 0
        assertEquals(0, out.getShort("s26", 0));
        assertEquals(0, out.getShort("s30", 0));
    }

    /** merging AHDC or ATOF removes every reconstructed ALERT bank; AHDC::adc is removed only with AHDC */
    @Test
    public void staleBanksRemoved() {
        for (String det : new String[]{"AHDC", "ATOF"}) {
            DataEvent mc = newEvent();
            appendWF(mc, MC_CHAN, MC_TS, MC_TIME, mcSamples());
            appendATOF(mc, new int[][]{{1,0,10,0,1000,500,3}});
            mc.appendBank(mc.createBank("AHDC::adc", 1));
            for (String b : EventMergerConstants.ALERTRECBANKS)
                if (schema.hasSchema(b)) mc.appendBank(mc.createBank(b, 1));
            assertTrue(mc.hasBank("AHDC::kftrack") && mc.hasBank("ATOF::hits") && mc.hasBank("ALERT::projections"));

            merger(false, true, det).mergeEvents(mc, Arrays.asList(newEvent(), newEvent()));

            assertEquals(3, mc.getBank("AHDC::wf").rows());
            assertEquals(1, mc.getBank("ATOF::tdc").rows());
            for (String b : EventMergerConstants.ALERTRECBANKS) assertFalse(det + " kept " + b, mc.hasBank(b));
            assertEquals(det.equals("ATOF"), mc.hasBank("AHDC::adc"));
        }
    }

    /** AHDC::adc stays when the merged event has no AHDC::wf to rebuild it from */
    @Test
    public void adcKeptWithoutWaveforms() {
        DataEvent mc = newEvent();
        mc.appendBank(mc.createBank("AHDC::adc", 2));
        merger(false, true, "AHDC").mergeEvents(mc, Arrays.asList(newEvent(), newEvent()));
        assertFalse(mc.hasBank("AHDC::wf"));
        assertEquals(2, mc.getBank("AHDC::adc").rows());

        DataEvent bg = newEvent();
        appendWF(bg, new int[][]{{1,31,2,0}}, new long[]{0}, new int[]{0}, new int[][]{flat(267)});
        merger(false, true, "AHDC").mergeEvents(mc, Arrays.asList(bg, newEvent()));
        assertEquals(1, mc.getBank("AHDC::wf").rows());
        assertFalse(mc.hasBank("AHDC::adc"));
    }

    // ---------------------------------------------------------------- background row edges

    private static final int NW = 20;    // stored samples, the rest are padding zeros

    /** NW stored samples at ped, with v[i] added to sample first+i */
    private static int[] row(int ped, int first, int... v) {
        int[] s = new int[NS];
        Arrays.fill(s, 0, NW, ped);
        for(int i=0; i<v.length; i++) s[first+i] += v[i];
        return s;
    }

    private static final int[] PULSE = {200, 700, 1000, 900, 700, 450, 250, 100};
    private static final int[] TAIL  = {1000, 750, 500, 300, 150, 50};

    /** merge background rows (one per background event) at the given sample times on one wire */
    private static DataEvent mergeWire(int[] signal, int[] times, int[]... bgs) {
        DataEvent mc = newEvent();
        appendWF(mc, new int[][]{{1,11,5,0}}, new long[]{0}, new int[]{0}, new int[][]{signal});
        DataEvent[] events = new DataEvent[2*bgs.length];
        for(int i=0; i<events.length; i++) events[i] = newEvent();
        for(int i=0; i<bgs.length; i++)
            appendWF(events[i], new int[][]{{1,11,5,0}}, new long[]{0}, new int[]{times[i]}, new int[][]{bgs[i]});
        merger(false, true, "AHDC").mergeEvents(mc, Arrays.asList(events));
        return mc;
    }

    private static int[] samples(DataEvent event, int r) {
        int[] s = new int[NS];
        for(int i=0; i<NS; i++) s[i] = event.getBank("AHDC::wf").getShort("s"+(i+1), r);
        return s;
    }

    /** background row starts on a pulse tail and ends before the signal row: no step after its last sample */
    @Test
    public void backgroundEndsBeforeSignal() {
        int[] mc = row(300, 4, PULSE), bg = row(260, 0, TAIL);
        DataEvent event = mergeWire(mc, new int[]{-6}, bg);    // k = 6
        int[] out = samples(event, 0);
        for(int i=0; i<NW; i++)
            assertEquals("sample " + i, mc[i] - 300 + bg[Math.min(i+6, NW-1)], out[i]);
        // the extracted pulse is the simulated one
        DataEvent ref = newEvent();
        appendWF(ref, new int[][]{{1,11,5,0}}, new long[]{0}, new int[]{0}, new int[][]{mc});
        new ModeAHDC().update(NS, null, ref, "AHDC::wf", "AHDC::adc");
        new ModeAHDC().update(NS, null, event, "AHDC::wf", "AHDC::adc");
        for(String column : new String[]{"ADC", "leadingEdgeTime", "timeOverThreshold", "wfType"})
            assertEquals(column, ((HipoDataBank) ref.getBank("AHDC::adc")).getBank().getValue(column, 0),
                                 ((HipoDataBank) event.getBank("AHDC::adc")).getBank().getValue(column, 0), 1e-3);
    }

    /** background row starts on a pulse tail after the signal row begins: its first sample is held before it */
    @Test
    public void backgroundStartsAfterSignal() {
        int[] mc = row(300, 10, PULSE), bg = row(260, 0, TAIL);
        int[] out = samples(mergeWire(mc, new int[]{5}, bg), 0);    // k = -5
        for(int i=0; i<NW; i++)
            assertEquals("sample " + i, mc[i] - 300 + bg[Math.max(i-5, 0)], out[i]);
    }

    /** -x 2: a second background row that starts on a pulse tail adds the tail, without steps or holes */
    @Test
    public void secondBackgroundStartsHigh() {
        int[] mc = row(300, 8, PULSE), bg1 = row(260, 0), bg2 = row(270, 0, TAIL);
        for(int time : new int[]{0, -6, 5}) {
            int[] out = samples(mergeWire(mc, new int[]{0, time}, bg1, bg2), 0);
            for(int i=0; i<NW; i++) {
                int j = Math.max(0, Math.min(NW-1, i-time));
                assertEquals("time " + time + " sample " + i, mc[i] - 300 + 260 + bg2[j] - 270, out[i]);
            }
        }
    }

    /** -x 2: the sum is clipped to [0, 4095] */
    @Test
    public void clippingWithTwoBackgrounds() {
        int[] mc = row(300, 8, 3000), bg1 = row(260, 8, 700), bg2 = row(270, 8, 700);
        mc[12]  = 200;
        bg1[12] = 0;
        int[] out = samples(mergeWire(mc, new int[]{0, 0}, bg1, bg2), 0);
        assertEquals(4095, out[8]);
        assertEquals(260, out[7]);
        assertEquals(0, out[12]);
    }

    /** the 8 ns phases enter the sample offset with the right sign */
    @Test
    public void sharedWireDifferentPhases() {
        int[] bg = row(260, 0);
        bg[9] = 660;
        // signal sampled 40 ns later than the background: signal sample 8 is nearest to background sample 9
        for(int[] c : new int[][]{{5, 0, 8}, {0, 5, 10}}) {
            DataEvent mc = newEvent(), b = newEvent();
            appendWF(mc, new int[][]{{1,11,5,0}}, new long[]{c[0]}, new int[]{0}, new int[][]{row(300, 0)});
            appendWF(b,  new int[][]{{1,11,5,0}}, new long[]{c[1]}, new int[]{0}, new int[][]{bg});
            merger(false, true, "AHDC").mergeEvents(mc, Arrays.asList(b, newEvent()));
            for(int i=0; i<NW; i++) assertEquals(i==c[2] ? 660 : 260, samples(mc, 0)[i]);
        }
    }

    /** AHDC::adc value of row r after the pulse extraction */
    private static double adc(DataEvent event, String column, int r) {
        DataEvent copy = newEvent();
        copy.appendBank(event.getBank("AHDC::wf"));
        new ModeAHDC().update(NS, null, copy, "AHDC::wf", "AHDC::adc");
        return ((HipoDataBank) copy.getBank("AHDC::adc")).getBank().getValue(column, r);
    }

    private static DataEvent wireEvent(int[] samples) {
        DataEvent event = newEvent();
        appendWF(event, new int[][]{{1,11,5,0}}, new long[]{0}, new int[]{0}, new int[][]{samples});
        return event;
    }

    /** a large pulse that rises within the first samples, or a pulse after the tail of another one,
     *  is not shifted down */
    @Test
    public void signalPedestalNotRaisedByPulse() {
        int[] early = row(300, 2, 900, 2400, 3100, 2700, 2000, 1500, 1200, 1000, 850, 750, 650, 600, 550, 500, 450, 420, 400, 380);
        int[] tail  = row(300, 0, 1500, 900, 500, 250, 100, 0, 0, 0, 0, 200, 700, 1000, 900, 700, 450, 250, 100);
        int[] bg    = row(250, 0);
        for(int[] mc : new int[][]{early, tail}) {
            DataEvent event = mergeWire(mc, new int[]{0}, bg);
            int[] out = samples(event, 0);
            for(int i=0; i<NW; i++) assertEquals("sample " + i, mc[i] - 300 + 250, out[i]);
            for(String column : new String[]{"ADC", "leadingEdgeTime", "wfType"})
                assertEquals(column, adc(wireEvent(mc), column, 0), adc(event, column, 0), 1e-3);
        }
    }

    /** a saturated signal stays saturated, also if its pulse starts at the first sample or on low background */
    @Test
    public void saturationKept() {
        int[] early = row(300, 2, 1000, 3300, 3795, 3795, 3795, 3795, 3795, 3000, 2200, 1500, 1000, 600, 300, 100);
        int[] first = row(300, 0, 700, 2500, 3795, 3795, 3795, 3795, 3795, 3000, 2200, 1500, 1200, 1100, 1000, 950,
                                  930, 920, 910, 905, 900, 900);
        int[] low   = row(300, 8, 1500, 3400, 3400, 3400, 3400, 3400, 2000, 1000, 500);
        for(int[] mc : new int[][]{early, first, low}) {
            DataEvent event = mergeWire(mc, new int[]{0}, row(150, 0));
            assertEquals(1, adc(wireEvent(mc), "wfType", 0), 0);
            assertEquals(1, adc(event, "wfType", 0), 0);
            int[] out = samples(event, 0);
            for(int i=0; i<NW; i++) assertEquals("sample " + i, mc[i]>3600, out[i]>3600);
        }
        // the same for a saturated background pulse on a small negative fluctuation of the signal
        int[] mc = row(300, 0), bg = row(300, 6, 1000, 3310, 3310, 3310, 3310, 1500, 600);
        for(int i=7; i<11; i++) mc[i] -= 20;
        assertEquals(1, adc(mergeWire(mc, new int[]{0}, bg), "wfType", 0), 0);
    }

    /** with the simulated noise (300 +- 15) the baseline is unbiased and an ordinary pulse is unchanged */
    @Test
    public void ordinaryPulseWithNoise() {
        Random random = new Random(5);
        int n = 500;
        double sum = 0;
        for(int e=0; e<n; e++) {
            int[] mc = row(300, 8, PULSE);
            for(int i=0; i<NW; i++) mc[i] += (int) Math.round(15*random.nextGaussian());
            DataEvent event = mergeWire(mc, new int[]{0}, row(260, 0));
            int offset = samples(event, 0)[0] - (mc[0] - 300 + 260);
            sum += offset;
            assertTrue("offset " + offset, Math.abs(offset) < 60);
            for(int i=0; i<NW; i++) assertEquals(mc[i] - 300 + 260 + offset, samples(event, 0)[i]);
            for(String column : new String[]{"ADC", "leadingEdgeTime", "wfType"})
                assertEquals(column, adc(wireEvent(mc), column, 0), adc(event, column, 0), 1e-2);
        }
        assertEquals(0, sum/n, 3);
    }

    /** rows with few stored samples */
    @Test
    public void shortSignalRows() {
        for(int n=1; n<=5; n++) {
            int[] mc = new int[NS];
            Arrays.fill(mc, 0, n, 300);
            int[] out = samples(mergeWire(mc, new int[]{0}, row(260, 0)), 0);
            for(int i=0; i<NS; i++) assertEquals(i<n ? 260 : 0, out[i]);
        }
    }

    /** two separate signal rows on one wire each get the background of their own time window */
    @Test
    public void separateSignalRows() {
        int[] first = new int[NS], second = new int[NS], bg = row(260, 0);
        for(int i=0; i<8; i++) {
            first[i]  = 300 + (i==5 ? 500 : 0);
            second[i] = 310 + (i==6 ? 600 : 0);
        }
        bg[4]  += 100;
        bg[15] += 200;
        DataEvent mc = newEvent(), b1 = newEvent(), b2 = newEvent();
        appendWF(mc, new int[][]{{1,11,5,0},{1,11,5,0}}, new long[]{0,0}, new int[]{0,12}, new int[][]{first, second});
        appendWF(b1, new int[][]{{1,11,5,0}}, new long[]{0}, new int[]{0}, new int[][]{bg});
        appendWF(b2, new int[][]{{1,11,5,0}}, new long[]{0}, new int[]{0}, new int[][]{bg});
        merger(false, true, "AHDC").mergeEvents(mc, Arrays.asList(b1, b2, newEvent(), newEvent()));
        assertEquals(2, mc.getBank("AHDC::wf").rows());
        for(int i=0; i<8; i++) {
            assertEquals(260 + (i==5 ? 500 : 0) + (i==4 ? 200 : 0), samples(mc, 0)[i]);
            assertEquals(260 + (i==6 ? 600 : 0) + (i==3 ? 400 : 0), samples(mc, 1)[i]);
        }
    }

    /** two signal rows on one wire that overlap in time are both kept in place, the background is added to the first */
    @Test
    public void repeatedSignalRows() {
        DataEvent mc = newEvent(), bg = newEvent();
        appendWF(mc, new int[][]{{1,11,5,0},{1,11,5,0}}, new long[]{0,0}, new int[]{0,0},
                 new int[][]{row(300, 8, PULSE), row(310, 9, PULSE)});
        appendWF(bg, new int[][]{{1,11,5,0}}, new long[]{0}, new int[]{0}, new int[][]{row(260, 0)});
        merger(false, true, "AHDC").mergeEvents(mc, Arrays.asList(bg, newEvent()));
        assertEquals(2, mc.getBank("AHDC::wf").rows());
        assertArrayEquals(row(260, 8, PULSE), samples(mc, 0));
        assertArrayEquals(row(310, 9, PULSE), samples(mc, 1));
    }

    /** two separate background pulses on a wire without signal stay two rows; -x 2 adds to the one it overlaps */
    @Test
    public void repeatedBackgroundRows() {
        int[] early = new int[NS], late = new int[NS], other = new int[NS];
        for(int i=0; i<8; i++) {
            early[i] = 260 + PULSE[i];
            late[i]  = 265 + PULSE[7-i];
            other[i] = 270 + (i==4 ? 400 : 0);
        }
        int[][] wire = {{1,31,2,0},{1,31,2,0}};
        for(double shift : new double[]{0, -96}) {
            DataEvent mc = newEvent(), bg1 = newEvent(), bg2 = newEvent();
            appendWF(mc, MC_CHAN, MC_TS, MC_TIME, mcSamples());
            appendWF(bg1, wire, new long[]{0,0}, new int[]{0,12}, new int[][]{early, late});
            appendWF(bg2, new int[][]{wire[0]}, new long[]{0}, new int[]{12}, new int[][]{other});
            EventMerger merger = merger(false, true, "AHDC");
            merger.setTimeShift(DetectorType.AHDC, shift);
            merger.mergeEvents(mc, Arrays.asList(bg1, bg2, newEvent(), newEvent()));
            DataBank out = mc.getBank("AHDC::wf");
            int n = (int) (shift/48);
            assertEquals(5, out.rows());
            assertEquals(n, out.getInt("time", 3));
            assertEquals(12+n, out.getInt("time", 4));
            assertArrayEquals(early, samples(mc, 3));
            int[] sum = late.clone();
            sum[4] += 400;
            assertArrayEquals(sum, samples(mc, 4));

            // merging again into the merged event gives the same as one more background event
            DataEvent bg3 = newEvent();
            appendWF(bg3, new int[][]{wire[0]}, new long[]{0}, new int[]{12}, new int[][]{other});
            merger.mergeEvents(mc, Arrays.asList(bg3, newEvent()));
            sum[4] += 400;
            assertEquals(5, mc.getBank("AHDC::wf").rows());
            assertArrayEquals(early, samples(mc, 3));
            assertArrayEquals(sum, samples(mc, 4));
        }
    }

    /** background rows outside the selected layers are not merged */
    @Test
    public void layerFilter() {
        DataEvent mc = newEvent(), bg = newEvent();
        appendWF(mc, MC_CHAN, MC_TS, MC_TIME, mcSamples());
        appendWF(bg, new int[][]{{1,21,7,0},{1,11,9,0},{1,31,2,0}}, new long[]{0,0,0}, new int[]{0,0,0},
                 new int[][]{flat(300), flat(300), flat(300)});
        ADCTDCMerger m = new ADCTDCMerger(new EventMergerConstants(), mc, Arrays.asList(bg));
        DataBank out = m.mergeWFs(DetectorType.AHDC, Arrays.asList(11), Arrays.asList("AHDC::wf"));
        assertEquals(4, out.rows());
        assertSameRow(((HipoDataBank) mc.getBank("AHDC::wf")).getBank(), 1, ((HipoDataBank) out).getBank(), 1);
        assertEquals(11, out.getByte("layer", 3));
        assertEquals(9,  out.getShort("component", 3));
    }

    /** -atofShift and -ahdcShift given on the command line move the background later */
    @Test
    public void shiftsFromCommandLine() throws Exception {
        Path tmp = Files.createTempDirectory("alert-merger-test-");
        try {
            DataEvent mc = newEvent(), bg = newEvent();
            appendATOF(mc, new int[][]{{1,0,10,0,1000,500,3}});
            appendWF(mc, new int[][]{{1,11,5,0}}, new long[]{0}, new int[]{0}, new int[][]{row(300, 0)});
            appendATOF(bg, new int[][]{{2,0,10,0,2000,300,1}});
            appendWF(bg, new int[][]{{1,31,2,0}}, new long[]{0}, new int[]{0}, new int[][]{row(260, 0)});
            String[] files = {tmp.resolve("mc.hipo").toString(), tmp.resolve("bg.hipo").toString()};
            for(int f=0; f<2; f++) {
                HipoDataSync w = new HipoDataSync(schema);
                w.open(files[f]);
                w.writeEvent(f==0 ? mc : bg);
                if(f==1) w.writeEvent(newEvent());
                w.close();
            }
            String out = tmp.resolve("out.hipo").toString();
            EventMerger.main(new String[]{"-i", files[0], "-o", out, "-d", "AHDC,ATOF",
                                          "-atofShift", "400", "-ahdcShift", "96", files[1]});
            HipoDataSource r = new HipoDataSource();
            r.open(out);
            DataEvent merged = r.getNextEvent();
            r.close();
            assertEquals(1000, merged.getBank("ATOF::tdc").getInt("TDC", 0));
            assertEquals(2400, merged.getBank("ATOF::tdc").getInt("TDC", 1));
            assertEquals(0, merged.getBank("AHDC::wf").getInt("time", 0));
            assertEquals(2, merged.getBank("AHDC::wf").getInt("time", 1));
        } finally {
            Files.walk(tmp).sorted((a, b) -> b.compareTo(a)).forEach(p -> p.toFile().delete());
        }
    }

    /** -d FTOF,ECAL: the merger fetches 2*scale background events per signal event (bg1 and bg2 halves) */
    @Test
    public void fetchesTwiceScaleBackgroundEvents() throws Exception {
        Path tmp = Files.createTempDirectory("alert-merger-test-");
        try {
            Path bgFile = tmp.resolve("bg.hipo");
            HipoDataSync w = new HipoDataSync(schema);
            w.open(bgFile.toString());
            for (int i = 1; i <= 6; i++) {
                w.writeEvent(newEvent(i));
            }
            w.close();

            EventMerger merger = merger(true, true, "FTOF", "ECAL");
            assertTrue(merger.setBgFiles(Arrays.asList(bgFile.toString()), 2, false));
            assertTrue(merger.mergeEvents(newEvent()));
            // scale 2 consumed 4 events: the next one is event 5
            List<DataEvent> next = merger.getBackgroundEvents(1);
            assertEquals(5, next.get(0).getBank("RUN::config").getInt("event", 0));
        } finally {
            Files.walk(tmp).sorted((a, b) -> b.compareTo(a)).forEach(p -> p.toFile().delete());
        }
    }
}
