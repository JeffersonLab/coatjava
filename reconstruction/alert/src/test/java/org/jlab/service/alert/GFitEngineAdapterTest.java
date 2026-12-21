package org.jlab.service.alert;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.jlab.io.base.DataBank;
import org.jlab.io.base.DataEvent;
import org.jlab.rec.ahdc.GlobalFit.AtofPositionTable;
import org.jlab.rec.ahdc.GlobalFit.CcdbConstants;
import org.jlab.rec.ahdc.GlobalFit.CellGeometry;
import org.jlab.rec.ahdc.GlobalFit.FieldGrid;
import org.jlab.rec.ahdc.GlobalFit.GFitConfig;
import org.jlab.rec.ahdc.GlobalFit.GFitEvent;
import org.jlab.rec.ahdc.GlobalFit.GFitResult;
import org.jlab.rec.ahdc.GlobalFit.GFitTrack;
import org.jlab.rec.ahdc.GlobalFit.GFitWorkspace;
import org.jlab.rec.ahdc.GlobalFit.HitRecovery;
import org.jlab.rec.ahdc.GlobalFit.MaterialStack;
import org.jlab.rec.ahdc.GlobalFit.Propagator;
import org.jlab.rec.ahdc.Hit.Hit;
import org.jlab.rec.ahdc.Hit.HitReader;
import org.jlab.utils.groups.IndexedTable;
import org.jlab.rec.alert.AlertTier1;
import org.junit.Test;

/**
 * GFitEngineAdapter input building, recovery pool, rows, regime selection, per-track failure handling and the
 * AHDC::gtrack schema, on synthetic input and without engine init().
 */
public class GFitEngineAdapterTest {

    /** An event without banks that carries the full dictionary (the ATOF test event with its banks removed). */
    private static DataEvent emptyEvent() {
        if (System.getProperty("CLAS12DIR") == null) System.setProperty("CLAS12DIR", "../../");
        org.jlab.io.hipo.HipoDataEvent ev = org.jlab.analysis.physics.TestEvent.get(org.jlab.detector.base.DetectorType.ATOF);
        ev.removeBanks(ev.getBankList());
        return ev;
    }

    /** Eight layers of axial wires at the nominal layer radii, 47 to 99 wires, between the end plates. */
    private static CellGeometry geometry() {
        int[] nw = {47, 56, 56, 72, 72, 87, 87, 99};
        double[] rad = {32., 38., 42., 48., 52., 58., 62., 68.};
        int[] layoff = new int[9];
        for (int i = 0; i < 8; i++) layoff[i + 1] = layoff[i] + nw[i];
        double[] wo = new double[3 * layoff[8]], we = new double[3 * layoff[8]];
        for (int li = 0; li < 8; li++) {
            for (int w = 0; w < nw[li]; w++) {
                int g = layoff[li] + w;
                double a = 2 * Math.PI * w / nw[li];
                wo[3 * g] = we[3 * g] = rad[li] * Math.cos(a);
                wo[3 * g + 1] = we[3 * g + 1] = rad[li] * Math.sin(a);
                wo[3 * g + 2] = -188.0;
                we[3 * g + 2] = 162.5;
            }
        }
        return CellGeometry.fromWireEnds(wo, we, layoff);
    }

    /** A uniform 5 T solenoid on the grid of the engine. */
    private static FieldGrid field() {
        int n = GFitEngineAdapter.FIELD_NR * GFitEngineAdapter.FIELD_NZ;
        double[] bz = new double[n];
        java.util.Arrays.fill(bz, 5.0);
        return FieldGrid.fromArrays(GFitEngineAdapter.FIELD_STEP, GFitEngineAdapter.FIELD_STEP, GFitEngineAdapter.FIELD_ZMIN, 0.0,
            GFitEngineAdapter.FIELD_NR, GFitEngineAdapter.FIELD_NZ, new double[n], bz);
    }

    private static Propagator propagator(double[] beam) {
        return new Propagator(field(), MaterialStack.standard(), beam[0], beam[1]);
    }

    private static AtofPositionTable atofTable() {
        return AtofPositionTable.fromKeys(k -> 0.0, new double[2 * 2 * AtofPositionTable.NBAR]);
    }

    private static GFitEngineAdapter.Fits fits(GFitConfig cfg, double[] beam) {
        return new GFitEngineAdapter.Fits(cfg, beam, propagator(beam), geometry(), atofTable(), true);
    }

    /** an event whose AHDC::adc rows are (layer byte, component) pairs, raw ADC 100 + row, leading edge 300 + row. */
    private static GFitEvent event(CellGeometry geo, int[] layer, int[] comp, double start) {
        GFitEvent ev = new GFitEvent();
        int n = layer.length;
        ev.startTime = start;
        ev.rAdc = new int[n]; ev.rWf = new int[n]; ev.rLet = new double[n]; ev.rTot = new double[n]; ev.rPed = new double[n];
        for (int r = 0; r < n; r++) { ev.rAdc[r] = 100 + r; ev.rLet[r] = 300 + r; ev.rTot[r] = 50; ev.rPed[r] = 200; }
        GFitEngineAdapter.wires(layer, comp, geo.layoff, ev);
        return ev;
    }

    @Test
    public void layerAndWireFromLayerByte() {
        CellGeometry geo = geometry();
        GFitEvent ev = event(geo, new int[] {11, 21, 51, 51, 12, 22, 51}, new int[] {1, 3, 99, 1, 1, 0, 100}, 30);
        int[] lo = geo.layoff;
        assertArrayEquals(new int[] {0, 1, 7, 7, -1, -1, -1}, ev.rLi);
        assertArrayEquals(new int[] {0, 2, 98, 0, -1, -1, -1}, ev.rWire);
        assertArrayEquals(new int[] {lo[0], lo[1] + 2, lo[7] + 98, lo[7], -1, -1, -1}, ev.eg);
    }

    @Test
    public void seedFromMomentum() {
        double[] s = GFitEngineAdapter.seed(100.0, 100.0, 0.0, 12.5);
        assertEquals(Math.PI / 4, s[0], 1e-15);
        assertEquals(Math.sqrt(2) * 0.1, s[1], 1e-15);
        assertEquals(Math.PI / 2, s[2], 1e-15);
        assertEquals(12.5, s[3], 0);
        assertTrue(Double.isNaN(GFitEngineAdapter.seed(Double.NaN, 1, 1, 0)[1]));
    }

    @Test
    public void trackInputs() {
        CellGeometry geo = geometry();
        GFitEvent ev = event(geo, new int[] {11, 21, 22, 31, 32}, new int[] {5, 6, 7, 8, 9}, 30);
        List<Hit> hits = new ArrayList<>();
        hits.add(new Hit(4, 3, 1, 8, 1.2, 0, 150.0));      // row 3
        hits.add(new Hit(1, 1, 1, 5, 0.4, 0, -5.0));       // row 0
        hits.add(new Hit(2, 2, 1, 6, Double.NaN, 0, 80));  // row 1, NaN doca: left out
        hits.add(new Hit(4, 3, 1, 8, 1.2, 0, 150.0));      // row 3 again: taken once
        hits.add(new Hit(3, 2, 2, 7, 2.0, 0, -30.0));      // row 2
        boolean[] in = new boolean[5];
        GFitTrack t = GFitEngineAdapter.track(7, hits, ev, geo, 2.0, new double[] {0.1, 0.4, 1.2, 3.0, 0}, in);
        assertEquals(7, t.trackid);
        assertArrayEquals(new int[] {0, 2, 3}, t.hrow);
        assertArrayEquals(new int[] {ev.eg[0], ev.eg[2], ev.eg[3]}, t.hg);
        assertArrayEquals(new double[] {0.4, 2.0, 1.2}, t.hm, 0);
        assertArrayEquals(new int[] {1, 2, 0}, t.hism);
        assertArrayEquals(new int[] {0, 2, 3}, t.hcls);
        assertEquals(2.0 * HitRecovery.kfError(100, -5.0), t.hsig[0], 0);
        assertEquals(2.0 * HitRecovery.kfError(103, 150.0), t.hsig[2], 0);
        assertEquals(geo.half[ev.eg[2]], t.hh[1], 0);
        assertEquals(0.4, t.seedP, 0);
        assertNull(t.hwft);
        assertArrayEquals(new boolean[] {true, true, true, true, false}, in);      // the NaN-doca row is on the track: not a candidate
    }

    private static IndexedTable t0Table(double t0) {
        IndexedTable t = new IndexedTable(3, "t0");
        for (int l : GFitEngineAdapter.LAYERS) for (int w = 1; w <= 99; w++) {
            t.addEntry(1, l, w);
            t.setDoubleValue(t0, "t0", 1, l, w);
        }
        return t;
    }

    private static IndexedTable t2dTable() {
        String[] c = new String[16];
        for (int i = 0; i < 16; i++) c[i] = "c" + i;
        IndexedTable t = new IndexedTable(3, String.join(":", c));
        double[] v = {0.1, 0.02, 0.3, 0.015, 0.5, 0.01, 60, 10, 160, 20, 0, 0, 0, 0, 0, 0};
        for (int l : GFitEngineAdapter.LAYERS) for (int w = 1; w <= 99; w++) {
            t.addEntry(1, l, w);
            for (int i = 0; i < 16; i++) t.setDoubleValue(v[i], c[i], 1, l, w);
        }
        return t;
    }

    @Test
    public void poolFromRowsOnNoTrack() {
        CellGeometry geo = geometry();
        GFitEvent ev = event(geo, new int[] {11, 21, 22, 12}, new int[] {5, 6, 7, 1}, 30);
        IndexedTable t2d = t2dTable();
        boolean[] in = {true, false, false, false};      // row 0 on a track, rows 1, 2 pruned or never on one, row 3 unknown layer
        GFitEngineAdapter.pool(ev, in, GFitConfig.stockDefault(), t0Table(200), t2d);
        assertArrayEquals(new int[] {1, 2}, ev.pEv);
        assertArrayEquals(new int[] {ev.eg[1], ev.eg[2]}, ev.pG);
        assertEquals(301 - 200 - 30, ev.pTime[0], 0);
        assertEquals(HitReader.timeToDistance(1, 21, 6, 71.0, t2d), ev.pDoca[0], 0);
        assertEquals(50.0, ev.pTot[1], 0);
        GFitEvent nostart = event(geo, new int[] {11, 21}, new int[] {5, 6}, Double.NaN);
        GFitEngineAdapter.pool(nostart, new boolean[2], GFitConfig.stockDefault(), t0Table(200), t2d);
        assertEquals(0, nostart.nPool());
    }

    /** a fit stub: status 0 at a fixed state, throws for the track with id 2. */
    private static final class Stub implements GFitEngineAdapter.TrackFit {
        @Override
        public int fit(GFitTrack t, GFitEvent ev, boolean zPrior, GFitWorkspace ws, GFitResult out) {
            if (t.trackid == 2) throw new IllegalStateException("stub");
            out.status = 0; out.u[0] = 0.5; out.u[1] = 0.3; out.u[2] = Math.log(0.25); out.u[3] = -12; out.u[4] = 1.1;
            out.cov[0] = 0.04; out.cov[1] = 0.001; out.cov[2 * GFitConfig.NPAR + 2] = 0.002; out.cost = 7.5; out.nh = t.nHits();
            return 1;
        }

        @Override
        public int[] atof(GFitResult r, GFitEvent ev, GFitEngineAdapter.Scratch s) { return new int[] {3, 1, 4}; }

        @Override
        public double[] beam() { return new double[] {-1.05, 0.0}; }
    }

    private static GFitTrack stubTrack(int id) {
        return new GFitTrack(id, new int[] {1, 2, 3}, new double[3], new double[3], new double[3], new int[3], new int[3],
            new int[3], 0, 0.3, 1, 0);
    }

    @Test
    public void fitThrows() {
        GFitTrack[] t = {stubTrack(1), stubTrack(2), stubTrack(3)};
        GFitEngineAdapter.Row[] rows = new GFitEngineAdapter.Row[3];
        GFitEvent ev = new GFitEvent();
        ev.ze = 70;
        GFitEngineAdapter.fitTracks(new Stub(), t, new int[] {0, 128, 0}, ev, true, new GFitEngineAdapter.Scratch(), rows);
        for (int k : new int[] {0, 2}) {
            assertEquals(k + 1, rows[k].trackid);
            assertEquals(0, rows[k].status);
            assertEquals(250.0, rows[k].p, 1e-12);
            assertEquals(1, rows[k].nAdded);
            assertEquals(3, rows[k].atofSector);
        }
        assertEquals(2, rows[1].trackid);
        assertEquals(4, rows[1].status);
        assertEquals(128, rows[1].flags);
        assertTrue(Double.isNaN(rows[1].p) && Double.isNaN(rows[1].cost));
        assertEquals(-1, rows[1].atofSector);
        assertEquals(70, ev.ze, 0);
    }

    /** a track in skip is left as the caller set it (gfitMinHits). */
    @Test
    public void skippedTrackKeepsItsRow() {
        GFitTrack[] t = {stubTrack(1), stubTrack(3)};
        GFitEngineAdapter.Row kept = new GFitEngineAdapter.Row();
        kept.trackid = 3;
        kept.status = GFitEngineAdapter.STATUS_KF_ONLY;
        GFitEngineAdapter.Row[] rows = {null, kept};
        GFitEngineAdapter.fitTracks(new Stub(), t, new int[] {0, 0}, new GFitEvent(), true, new GFitEngineAdapter.Scratch(), rows,
            new boolean[] {false, true});
        assertEquals(0, rows[0].status);
        assertSame(kept, rows[1]);
    }

    @Test
    public void rowFromResult() {
        GFitResult r = new GFitResult(10);
        new Stub().fit(stubTrack(1), null, true, null, r);
        r.flags = 9;
        GFitEngineAdapter.Row w = GFitEngineAdapter.Row.of(5, r, 64, 2, new int[] {-1, -1, -1}, new double[] {-1.05, 0.0});
        assertEquals(9 | 64, w.flags);
        assertEquals(-1.05 - 0.5 * Math.sin(0.3), w.x, 1e-12);
        assertEquals(0.5 * Math.cos(0.3), w.y, 1e-12);
        assertEquals(-12, w.z, 0);
        assertEquals(250 * Math.sin(1.1) * Math.cos(0.3), w.px, 1e-9);
        assertEquals(250 * Math.cos(1.1), w.pz, 1e-9);
        assertEquals(0.04, w.cov[0], 0);       // c00
        assertEquals(0.001, w.cov[1], 0);      // c01
        assertEquals(0.002, w.cov[9], 0);      // c22 (ln p)
        r.u[1] = 3 * Math.PI / 2;
        assertEquals(-Math.PI / 2, GFitEngineAdapter.Row.of(5, r, 0, 0, new int[] {-1, -1, -1}, new double[2]).phi0, 1e-12);
        r.status = 1;
        GFitEngineAdapter.Row bad = GFitEngineAdapter.Row.of(5, r, 0, 0, new int[] {-1, -1, -1}, new double[2]);
        assertTrue(Double.isNaN(bad.p) && Double.isNaN(bad.x) && Double.isNaN(bad.cov[0]));
        assertEquals(7.5, bad.cost, 0);
    }

    /** a track kept out of the fit by gfitMinHits: Kalman-filter state, status 5, flag 4096. */
    @Test
    public void kalmanOnlyRow() {
        DataEvent event = emptyEvent();
        DataBank kf = event.createBank("AHDC::kftrack", 1);
        kf.setFloat("x", 0, -1.0f); kf.setFloat("y", 0, 2.0f); kf.setFloat("z", 0, 30.0f);
        kf.setFloat("px", 0, 100.0f); kf.setFloat("py", 0, 100.0f); kf.setFloat("pz", 0, 0.0f);
        GFitEngineAdapter.Row w = GFitEngineAdapter.Row.kalman(9, kf, 0, GFitEngineAdapter.FLAG_NO_ELECTRON, 4, new double[] {-1.0, 0.0});
        assertEquals(GFitEngineAdapter.STATUS_KF_ONLY, w.status);
        assertEquals(GFitEngineAdapter.FLAG_KF_ONLY | GFitEngineAdapter.FLAG_NO_ELECTRON, w.flags);
        assertEquals(4, w.nHits);
        assertEquals(Math.sqrt(2) * 100.0, w.p, 1e-4);
        assertEquals(Math.PI / 4, w.phi0, 1e-6);
        assertEquals(Math.PI / 2, w.theta, 1e-6);
        assertEquals(30.0, w.z0, 0);
        assertEquals(-1, w.atofSector);
        assertTrue(Double.isNaN(w.cost) && Double.isNaN(w.cov[0]));
    }

    /** the kftrack row of a track is found by trackid, and a track without one gets a NaN row / helix seed. */
    @Test
    public void kftrackRowIsMatchedByTrackid() {
        DataEvent event = emptyEvent();
        DataBank kf = event.createBank("AHDC::kftrack", 1);
        kf.setInt("trackid", 0, 3);
        kf.setFloat("px", 0, 100.0f); kf.setFloat("py", 0, 100.0f); kf.setFloat("pz", 0, 0.0f);
        assertEquals(0, GFitEngineAdapter.kfRow(kf, 3));
        assertEquals(-1, GFitEngineAdapter.kfRow(kf, 1));
        assertEquals(-1, GFitEngineAdapter.kfRow(null, 3));
        double[] s = GFitEngineAdapter.seed(kf, -1, null, 1);
        assertTrue(Double.isNaN(s[0]) && s[4] == 0);
        GFitEngineAdapter.Row w = GFitEngineAdapter.Row.kalman(1, kf, -1, 0, 4, new double[] {0.0, 0.0});
        assertEquals(GFitEngineAdapter.STATUS_KF_ONLY, w.status);
        assertTrue(Double.isNaN(w.p) && Double.isNaN(w.z0));
    }

    private static IndexedTable beam(double x, double y) {
        IndexedTable t = new IndexedTable(3, "x_offset:y_offset");
        t.addEntry(0, 0, 0);
        t.setDoubleValue(x, "x_offset", 0, 0, 0);
        t.setDoubleValue(y, "y_offset", 0, 0, 0);
        return t;
    }

    @Test
    public void beamIsTheRunBeamPosition() {
        Map<String, IndexedTable> m = new HashMap<>();
        m.put(CcdbConstants.BEAM, beam(0.052, -0.023));
        double[] b = new CcdbConstants((run, name) -> m.get(name)).beamXY(1);
        assertArrayEquals(new double[] {0.52, -0.23}, b, 1e-12);
        GFitEngineAdapter.Fits f = fits(GFitConfig.stockDefault(), b);
        assertEquals(0.52, f.cfg.beamX(), 1e-12);
        assertEquals(-0.23, f.cfg.beamY(), 1e-12);
        assertArrayEquals(b, f.beam(), 0);
    }

    /** the fit's electron vertex is the Kalman filter's constraint 10 vz - vz_shift (ALERTEngine: -67 mm torus > 0, -36 mm otherwise). */
    @Test
    public void electronVertexUsesTheKalmanFilterOffset() {
        double vz = 0.5; // cm
        assertEquals(10 * vz + 67.0, GFitEngineAdapter.zElectron(vz, -67.0, false), 0);
        assertEquals(10 * vz + 36.0, GFitEngineAdapter.zElectron(vz, -36.0, false), 0);
        assertEquals(10 * vz + 57.0, GFitEngineAdapter.zElectron(vz, -57.0, false), 0); // any other offset of the KF
        assertEquals(10 * vz, GFitEngineAdapter.zElectron(vz, -67.0, true), 0);         // simulation: no offset, as in the KF
    }

    /** a run without the beam table gets no AHDC::gtrack bank, and the event is left alone (the ATOF tables are optional). */
    @Test
    public void missingTableSkipsTheFit() {
        GFitEngineAdapter adapter = new GFitEngineAdapter(true, true, GFitConfig.Regime.HIGH, 0, Double.NaN);
        DataEvent event = emptyEvent();
        adapter.process(event, 1, null, (run, name) -> null, new ArrayList<>(), null, null, 0.0, false);
        assertFalse(event.hasBank("AHDC::gtrack"));
    }

    /** the occupancy gate: fewer than 14 raw wedges per event on average selects the low-rate fits, more the high-rate ones. */
    @Test
    public void regimeSelection() {
        double[] beam = {-1.05, 0.0};
        GFitEngineAdapter.Fits high = fits(GFitConfig.highRateDefault(), beam), low = fits(GFitConfig.lowRateDefault(), beam);
        GFitEngineAdapter.RunContext single = new GFitEngineAdapter.RunContext(1, null, Collections.emptyList(), high, null, null, null,
            GFitEngineAdapter.WEDGES_THRESH);
        assertSame(high, single.selectFits(emptyEvent()));

        GFitEngineAdapter.RunContext lowRun = new GFitEngineAdapter.RunContext(1, null, Collections.emptyList(), high, low, null, null,
            GFitEngineAdapter.WEDGES_THRESH);
        assertSame(low, lowRun.selectFits(atofEvent(9)));
        GFitEngineAdapter.RunContext highRun = new GFitEngineAdapter.RunContext(2, null, Collections.emptyList(), high, low, null, null,
            GFitEngineAdapter.WEDGES_THRESH);
        assertSame(high, highRun.selectFits(atofEvent(20)));
    }

    /** an event with n wedge rows (component other than 10) in ATOF::hits. */
    private static DataEvent atofEvent(int n) {
        DataEvent ev = emptyEvent();
        DataBank atof = ev.createBank("ATOF::hits", n + 1);
        for (int r = 0; r < n; r++) atof.setInt("component", r, 1);
        atof.setInt("component", n, 10);      // a bar row does not count
        ev.appendBank(atof);
        return ev;
    }

    @Test
    public void highRateAndLowRateConfigurations() {
        try {
            AlertTier1.set(true);
            GFitConfig high = GFitEngineAdapter.config(true, GFitConfig.Regime.HIGH);
            assertEquals(1.5, high.errScale(), 1e-12);
            assertTrue(high.barTimeFilter());
            assertTrue(high.reattachAfterFit());
            assertTrue(high.atofTimeHasStartSub());
            // AUTO builds the high-rate configuration; the low-rate one is picked per run by the occupancy
            assertEquals(1.5, GFitEngineAdapter.config(true, GFitConfig.Regime.AUTO).errScale(), 1e-12);

            GFitConfig low = GFitEngineAdapter.config(true, GFitConfig.Regime.LOW);
            assertEquals(2.0, low.errScale(), 1e-12);
            assertFalse(low.reattachAfterFit());
            assertFalse(GFitEngineAdapter.config(false, GFitConfig.Regime.HIGH).atofTimeHasStartSub());
        } finally {
            AlertTier1.set(false);
        }
    }

    @Test
    public void keyOffGivesStockFitConfig() {
        try {
            AlertTier1.set(false);
            GFitConfig stock = GFitConfig.stockDefault();
            for (GFitConfig c : new GFitConfig[] {
                    GFitEngineAdapter.config(true, GFitConfig.Regime.HIGH),
                    GFitEngineAdapter.config(true, GFitConfig.Regime.AUTO)}) {
                assertEquals(stock.errScale(), c.errScale(), 0);
                assertFalse(c.atofTaper());
                assertFalse(c.barTimeFilter());
                assertFalse(c.barCrosstalkVeto());
                assertFalse(c.reattachAfterFit());
                assertFalse(c.atofTimeHasStartSub());
            }
        } finally {
            AlertTier1.set(false);
        }
    }

    /** the columns Row writes are exactly those of the bank definition (AHDC::gtrack in etc/bankdefs/hipo4/alert.json). */
    @Test
    public void bankColumnsMatchRow() {
        DataEvent event = emptyEvent();
        DataBank b = event.createBank("AHDC::gtrack", 2);
        GFitResult r = new GFitResult(10);
        new Stub().fit(stubTrack(1), null, true, null, r);
        GFitEngineAdapter.Row.of(5, r, 64, 2, new int[] {3, 1, 4}, new double[] {-1.05, 0.0}).write(b, 0);
        r.status = 1;
        GFitEngineAdapter.Row.of(6, r, 0, 0, new int[] {-1, -1, -1}, new double[2]).write(b, 1);
        String[] names = {"trackid", "status", "flags", "x", "y", "z", "px", "py", "pz", "d0", "phi0", "p", "z0", "theta", "cost",
            "n_hits", "n_added", "n_iter", "n_min", "atof_sector", "atof_layer", "atof_component"};
        for (String n : names) assertTrue(n, b.getDescriptor().hasEntry(n));
        for (String n : GFitEngineAdapter.Row.COV) assertTrue(n, b.getDescriptor().hasEntry(n));
        assertEquals(5, b.getInt("trackid", 0));
        assertEquals(0, b.getByte("status", 0));
        assertEquals(64, b.getShort("flags", 0));
        assertEquals(250.0f, b.getFloat("p", 0), 1e-3);
        assertEquals(0.04f, b.getFloat("c00", 0), 1e-9);
        assertEquals(2, b.getShort("n_added", 0));
        assertEquals(4, b.getByte("atof_component", 0));
        assertEquals(1, b.getByte("status", 1));
        assertTrue(Float.isNaN(b.getFloat("p", 1)));
        assertEquals(-1, b.getByte("atof_sector", 1));
    }
}
