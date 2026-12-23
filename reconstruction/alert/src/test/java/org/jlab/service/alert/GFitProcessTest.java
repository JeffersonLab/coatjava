package org.jlab.service.alert;

import static org.junit.Assert.*;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jlab.analysis.physics.TestEvent;
import org.jlab.detector.base.DetectorType;
import org.jlab.geom.base.ConstantProvider;
import org.jlab.geom.detector.alert.AHDC.AlertDCDetector;
import org.jlab.geom.detector.alert.AHDC.AlertDCFactory;
import org.jlab.io.base.DataBank;
import org.jlab.io.hipo.HipoDataEvent;
import org.jlab.rec.ahdc.GlobalFit.CcdbConstants;
import org.jlab.rec.ahdc.GlobalFit.CellGeometry;
import org.jlab.rec.ahdc.GlobalFit.FieldGrid;
import org.jlab.rec.ahdc.GlobalFit.GFitConfig;
import org.jlab.rec.ahdc.GlobalFit.GFitEvent;
import org.jlab.rec.ahdc.GlobalFit.HelixModel;
import org.jlab.rec.ahdc.Hit.Hit;
import org.jlab.rec.ahdc.Hit.HitReader;
import org.jlab.rec.alert.AlertTier1;
import org.jlab.rec.alert.Track.Track;
import org.jlab.rec.alert.Track.TrackCandidate;
import org.jlab.utils.groups.IndexedTable;
import org.junit.After;
import org.junit.Test;

/** GFitEngineAdapter.process from banks to AHDC::gtrack for one proton in the AHDC geometry, with a uniform field instead of the map. */
public class GFitProcessTest {

    private static final ConstantProvider ZERO_CP = new ConstantProvider() {
        @Override public boolean hasConstant(String name) { return false; }
        @Override public int length(String name) { return 0; }
        @Override public double getDouble(String name, int row) { return 0.0; }
        @Override public int getInteger(String name, int row) { return 0; }
    };
    private static final double P = 400, PHI = 0.7, THETA = 1.45, Z = 5, T0 = 200, START = 90;
    private static final int LEFT_OUT = 3; // row of the hit that is not on the track

    private final AlertDCDetector det = new AlertDCFactory().createDetectorCLAS(ZERO_CP);
    private final CellGeometry geo = GFitEngineAdapter.geometry(det);
    private final Map<String, IndexedTable> ccdb = new HashMap<>();
    private double[] doca;
    private int[] layer, wire;

    @After
    public void restoreTier1() {
        AlertTier1.set(false);
    }

    private static IndexedTable table(String columns, double[] v) {
        IndexedTable t = new IndexedTable(3, columns);
        String[] c = columns.split("[/D:]+");
        for (int l : GFitEngineAdapter.LAYERS) for (int w = 1; w <= 99; w++) {
            t.addEntry(1, l, w);
            for (int i = 0; i < v.length; i++) t.setDoubleValue(v[i], c[i], 1, l, w);
        }
        return t;
    }

    /** hits of the proton (helix without energy loss) and the CCDB tables. */
    private void setUpTrack(double bz) {
        double[] u = {0, PHI, Math.log(P / 1000), Z, THETA};
        doca = new double[8]; layer = new int[8]; wire = new int[8];
        for (int li = 0; li < 8; li++) {
            doca[li] = 1e9;
            for (int g = geo.layoff[li]; g < geo.layoff[li + 1]; g++) {
                double d = Math.abs(HelixModel.hhit(u, geo.wo, geo.wu, g, -bz, 0, 0, new double[9], -1, false, new double[5], new double[15], new double[1]));
                if (d < doca[li]) { doca[li] = d; layer[li] = GFitEngineAdapter.LAYERS[li]; wire[li] = g - geo.layoff[li] + 1; }
            }
        }
        IndexedTable beam = new IndexedTable(3, "x_offset/D:y_offset/D");
        beam.addEntry(0, 0, 0);
        beam.setDoubleValue(0.0, "x_offset", 0, 0, 0);
        beam.setDoubleValue(0.0, "y_offset", 0, 0, 0);
        ccdb.put(CcdbConstants.BEAM, beam);
        ccdb.put(GFitEngineAdapter.T0_TABLE, table("t0/D", new double[] {T0}));
        ccdb.put(GFitEngineAdapter.T2D_TABLE, table("p1_int/D:p1_slope/D:p2_int/D:p2_slope/D:p3_int/D:p3_slope/D:t1_x0/D:t1_width/D:t2_x0/D:t2_width/D",
                new double[] {0, 0.02, 0, 0.02, 0, 0.02, 1e4, 1, 1e4, 1})); // doca = 0.02 time
    }

    private static HipoDataEvent emptyEvent() {
        String old = System.getProperty("CLAS12DIR");
        if (old == null) System.setProperty("CLAS12DIR", new File("../../etc/bankdefs/hipo4").isDirectory() ? "../../" : ".");
        HipoDataEvent ev = TestEvent.get(DetectorType.ATOF);
        if (old == null) System.clearProperty("CLAS12DIR");
        ev.removeBanks(ev.getBankList());
        return ev;
    }

    /** event with the 8 raw rows, an electron of the given status and the start time; vz in the lab. */
    private HipoDataEvent event(boolean mc, int status, double vzShift) {
        HipoDataEvent ev = emptyEvent();
        DataBank adc = ev.createBank("AHDC::adc", 8);
        for (int r = 0; r < 8; r++) {
            adc.setByte("sector", r, (byte) 1);
            adc.setByte("layer", r, (byte) layer[r]);
            adc.setShort("component", r, (short) wire[r]);
            adc.setInt("ADC", r, 500);
            adc.setFloat("timeOverThreshold", r, 400);
            adc.setFloat("ped", r, 200);
            adc.setFloat("leadingEdgeTime", r, (float) (doca[r] / 0.02 + T0 + (mc ? 0 : START)));
        }
        DataBank rec = ev.createBank("REC::Event", 1);
        rec.setFloat("startTime", 0, (float) START);
        DataBank el = ev.createBank("REC::Particle", 1);
        el.setInt("pid", 0, 11);
        el.setShort("status", 0, (short) status);
        el.setFloat("vz", 0, (float) ((Z + (mc ? 0 : vzShift)) / 10));
        ev.appendBanks(adc, rec, el);
        return ev;
    }

    /** the AHDC::gtrack bank of a track with every hit but {@link #LEFT_OUT}. */
    private DataBank gtrack(HipoDataEvent ev, boolean mc, double bz, double vzShift, IndexedTable status) {
        ArrayList<Hit> hits = new ArrayList<>();
        for (int r = 0; r < 8; r++) {
            if (r == LEFT_OUT) continue;
            Hit h = new Hit(r + 1, layer[r] / 10, layer[r] % 10, wire[r], doca[r], 500, doca[r] / 0.02);
            h.setWirePosition(det);
            hits.add(h);
        }
        Track t = new Track(new TrackCandidate(hits));
        t.set_trackId(1);
        DataBank kf = ev.createBank("AHDC::kftrack", 1);
        kf.setInt("trackid", 0, 1);
        kf.setFloat("px", 0, (float) (1.1 * P * Math.sin(THETA) * Math.cos(PHI + 0.03)));
        kf.setFloat("py", 0, (float) (1.1 * P * Math.sin(THETA) * Math.sin(PHI + 0.03)));
        kf.setFloat("pz", 0, (float) (1.1 * P * Math.cos(THETA)));
        kf.setFloat("z", 0, (float) Z);
        GFitEngineAdapter a = new GFitEngineAdapter(true, GFitConfig.Regime.HIGH, 0, Double.NaN) {
            @Override
            FieldGrid field(double shift) {
                int n = FIELD_NR * FIELD_NZ;
                double[] b = new double[n];
                java.util.Arrays.fill(b, bz);
                return FieldGrid.fromArrays(FIELD_STEP, FIELD_STEP, FIELD_ZMIN, shift, FIELD_NR, FIELD_NZ, new double[n], b);
            }
        };
        a.process(ev, 1, det, (run, name) -> ccdb.get(name), List.of(t), kf, null, vzShift, mc, status);
        assertTrue(ev.hasBank("AHDC::gtrack"));
        return ev.getBank("AHDC::gtrack");
    }

    private static double p(DataBank g) {
        return Math.sqrt(Math.pow(g.getFloat("px", 0), 2) + Math.pow(g.getFloat("py", 0), 2) + Math.pow(g.getFloat("pz", 0), 2));
    }

    /** data and simulation, both polarities, tier-1 off and on: the fit finds the proton and recovers the hit that is not on the track. */
    @Test
    public void processFitsAndRecovers() {
        for (boolean tier1 : new boolean[] {false, true}) for (boolean mc : new boolean[] {false, true}) for (double bz : new double[] {-5, 5}) {
            AlertTier1.set(tier1);
            setUpTrack(bz);
            String what = "tier1 " + tier1 + " mc " + mc + " bz " + bz;
            DataBank g = gtrack(event(mc, -2000, -67), mc, bz, -67, null);
            assertEquals(what, 1, g.rows());
            assertEquals(what, 0, g.getByte("status", 0));
            assertEquals(what, GFitEngineAdapter.FLAG_NO_ATOF_TERM, g.getShort("flags", 0) & (GFitEngineAdapter.FLAG_NO_ATOF_TERM | GFitEngineAdapter.FLAG_NO_ELECTRON));
            assertEquals(what, 1, g.getShort("n_added", 0));
            assertEquals(what, 8, g.getShort("n_hits", 0));
            assertEquals(what, P, p(g), 0.1 * P);
            assertEquals(what, Z, g.getFloat("z", 0), 10);
        }
    }

    /** the beam offset table (cm) moves the beam line of the fit in data and not in simulation. */
    @Test
    public void beamOffsetOnlyInData() {
        setUpTrack(-5);
        IndexedTable offset = new IndexedTable(3, "x_offset/D:y_offset/D");
        offset.addEntry(0, 0, 0);
        offset.setDoubleValue(0.1, "x_offset", 0, 0, 0);
        offset.setDoubleValue(0.0, "y_offset", 0, 0, 0);
        ccdb.put(CcdbConstants.BEAM_OFFSET, offset);
        for (boolean mc : new boolean[] {false, true}) {
            DataBank g = gtrack(event(mc, -2000, -36), mc, -5, -36, null);
            assertEquals("mc " + mc, 0, g.getByte("status", 0));
            assertEquals("mc " + mc, mc ? 0.0 : 1.0, g.getFloat("x", 0), 0.1); // the track passes the beam line
        }
    }

    /** a channel masked by the status table is not added back by the recovery. */
    @Test
    public void maskedChannelIsNotRecovered() {
        setUpTrack(-5);
        IndexedTable status = new IndexedTable(3, "status/I");
        status.addEntry(1, layer[LEFT_OUT], wire[LEFT_OUT]);
        status.setIntValue(3, "status", 1, layer[LEFT_OUT], wire[LEFT_OUT]);
        DataBank g = gtrack(event(false, -2000, -36), false, -5, -36, status);
        assertEquals(0, g.getByte("status", 0));
        assertEquals(0, g.getShort("n_added", 0));
    }

    /** a Forward Tagger electron gives no z prior: a wrong vz of it does not move the track. */
    @Test
    public void forwardTaggerElectronIsNoVertex() {
        setUpTrack(-5);
        HipoDataEvent ev = event(false, 1100, -36);
        assertNull(GFitEngineAdapter.electron(ev));
        assertNotNull(GFitEngineAdapter.electron(event(false, -2100, -36)));
        DataBank el = ev.getBank("REC::Particle");
        el.setFloat("vz", 0, 20f);
        ev.removeBank("REC::Particle");
        ev.appendBank(el);
        DataBank g = gtrack(ev, false, -5, -36, null);
        assertEquals(0, g.getByte("status", 0));
        assertEquals(GFitEngineAdapter.FLAG_NO_ELECTRON, g.getShort("flags", 0) & GFitEngineAdapter.FLAG_NO_ELECTRON);
        assertEquals(Z, g.getFloat("z", 0), 10);
    }

    /** the pool gives each raw row the time and distance of HitReader, in data and simulation, with tier-1 off and on. */
    @Test
    public void poolAgreesWithHitReader() {
        setUpTrack(-5);
        String[] n = {"t_min", "t_max", "tot_min", "tot_max", "adc_min", "adc_max", "ped_min", "ped_max"};
        IndexedTable cuts = table(String.join("/D:", n) + "/D", new double[] {-1000, 1000, 0, 1e4, 0, 1e4, 0, 1e4});
        IndexedTable one = table("totCorr/D", new double[] {1}), gain = table("gainCorr/D", new double[] {1});
        for (boolean tier1 : new boolean[] {false, true}) for (boolean mc : new boolean[] {false, true}) {
            AlertTier1.set(tier1);
            HipoDataEvent ev = event(mc, -2000, -36);
            IndexedTable t0 = ccdb.get(GFitEngineAdapter.T0_TABLE), t2d = ccdb.get(GFitEngineAdapter.T2D_TABLE);
            List<Hit> hits = new HitReader(ev, det, mc, cuts, t0, t2d, one, gain).get_AHDCHits();
            GFitEvent g = GFitEngineAdapter.event(ev, 0, mc ? 0 : START, geo);
            GFitEngineAdapter.pool(g, new boolean[8], GFitConfig.highRateDefault(), t0, t2d, null);
            assertEquals(8, hits.size());
            assertEquals(8, g.nPool());
            for (int r = 0; r < 8; r++) {
                assertEquals(hits.get(r).getTime(), g.pTime[r], 0);
                assertEquals(hits.get(r).getDoca(), g.pDoca[r], 0);
                assertEquals(doca[r], g.pDoca[r], 1e-3);
            }
        }
    }

    /** the helix-model field is minus the map field, and the map is read at lab z = AHDC z + shift. */
    @Test
    public void helixFieldFollowsTheMap() {
        int nr = 2, nz = 3;
        double[] bz = {-1, -2, -3, -1, -2, -3};
        FieldGrid at0 = FieldGrid.fromArrays(100, 10, -10, 0, nr, nz, new double[6], bz);
        FieldGrid shifted = FieldGrid.fromArrays(100, 10, -10, 10, nr, nz, new double[6], bz);
        assertEquals(2, GFitEngineAdapter.helixField(at0), 1e-12);
        assertEquals(3, GFitEngineAdapter.helixField(shifted), 1e-12);
    }
}
