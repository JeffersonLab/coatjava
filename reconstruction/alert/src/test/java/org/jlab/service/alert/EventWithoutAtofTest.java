package org.jlab.service.alert;

import static org.junit.Assert.*;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jlab.analysis.physics.TestEvent;
import org.jlab.detector.base.DetectorType;
import org.jlab.detector.calib.utils.ConstantsManager;
import org.jlab.geom.base.ConstantProvider;
import org.jlab.geom.detector.alert.AHDC.AlertDCDetector;
import org.jlab.geom.detector.alert.AHDC.AlertDCFactory;
import org.jlab.geom.detector.alert.ATOF.AlertTOFFactory;
import org.jlab.io.base.DataBank;
import org.jlab.io.hipo.HipoDataEvent;
import org.jlab.rec.ahdc.AHDCCluster.AHDCClusterFinder;
import org.jlab.rec.ahdc.GlobalFit.CcdbConstants;
import org.jlab.rec.ahdc.Hit.Hit;
import org.jlab.rec.ahdc.PreCluster.PreClusterFinder;
import org.jlab.rec.alert.AlertTier1;
import org.jlab.rec.alert.Track.AtofHitStub;
import org.jlab.rec.alert.Track.TrackCandidate;
import org.jlab.rec.alert.TrackFinding.Pass2TrackFinder;
import org.jlab.rec.alert.TrackFinding.TrackFinder;
import org.jlab.rec.alert.TrackFinding.TrackFinderResult;
import org.jlab.rec.alert.TrackFinding.pass2.EventContext;
import org.jlab.rec.alert.banks.RecoBankWriter;
import org.jlab.utils.groups.IndexedTable;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

/** The key kfWithoutAtof of ALERTEngine, on an event with one AHDC track and no ATOF bank. */
public class EventWithoutAtofTest {

    private static final int[] LAYERS = {11, 21, 22, 31, 32, 41, 42, 51};
    private static final double PHI = 0.7;

    private static final ConstantProvider ZERO_CP = new ConstantProvider() {
        @Override public boolean hasConstant(String name) { return false; }
        @Override public int length(String name) { return 0; }
        @Override public double getDouble(String name, int row) { return 0.0; }
        @Override public int getInteger(String name, int row) { return 0; }
    };

    private static String previousClas12Dir;
    /** the table of useBeamOffsetTable, null = not available. */
    private IndexedTable beamOffset;
    private final AlertDCDetector ahdc = new AlertDCFactory().createDetectorCLAS(ZERO_CP);

    @BeforeClass
    public static void setResourcePath() {
        previousClas12Dir = System.getProperty("CLAS12DIR");
        if (previousClas12Dir == null) System.setProperty("CLAS12DIR", new File("../../etc/bankdefs/hipo4").isDirectory() ? "../../" : ".");
    }

    @AfterClass
    public static void restoreResourcePath() {
        if (previousClas12Dir == null) System.clearProperty("CLAS12DIR");
    }

    @After
    public void restoreTier1() {
        AlertTier1.set(false);
    }

    private static void set(ALERTEngine engine, String field, Object value) throws ReflectiveOperationException {
        var f = ALERTEngine.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(engine, value);
    }

    private static IndexedTable xy(double x, double y) {
        IndexedTable t = new IndexedTable(3, "x_offset/D:y_offset/D");
        t.addEntry(0, 0, 0);
        t.setDoubleValue(x, "x_offset", 0, 0, 0);
        t.setDoubleValue(y, "y_offset", 0, 0, 0);
        return t;
    }

    /** An engine without init(), which needs the CCDB and the networks: unit gains, a beam position in cm, and a finder that puts all hits on one track. */
    private ALERTEngine engine(String kfWithoutAtof, double beamX, double beamY) throws ReflectiveOperationException {
        IndexedTable gains = new IndexedTable(3, "gainCorr/D");
        for (int l : LAYERS) for (int w = 1; w <= 99; w++) {
            gains.addEntry(1, l, w);
            gains.setDoubleValue(1.0, "gainCorr", 1, l, w);
        }
        IndexedTable beam = xy(beamX, beamY);
        ConstantsManager constants = new ConstantsManager() {
            @Override public IndexedTable getConstants(int run, String table) { return table.endsWith("gains") ? gains : beam; }
        };
        ALERTEngine engine = new ALERTEngine() {
            @Override public ConstantsManager getConstantsManager() { return constants; }
            @Override IndexedTable gfitTable(int run, String name) {
                return name.equals(CcdbConstants.BEAM_OFFSET) ? beamOffset : super.gfitTable(run, name);
            }
            @Override double field(double x, double y, double z) { return 5; }
        };
        Map<String, String> config = new HashMap<>();
        if (kfWithoutAtof != null) config.put("kfWithoutAtof", kfWithoutAtof);
        assertTrue(engine.readKfConfig(config::get));
        set(engine, "rbc", new RecoBankWriter());
        set(engine, "AHDC", ahdc);
        set(engine, "ATOF", new AlertTOFFactory().createDetectorCLAS(ZERO_CP));
        TrackFinder finder = (hits, atof) -> {
            PreClusterFinder preclusters = new PreClusterFinder();
            preclusters.findPreclusters(hits);
            AHDCClusterFinder clusters = new AHDCClusterFinder();
            clusters.findCluster(preclusters.get_AHDCPreClusters());
            return TrackFinderResult.ok(new ArrayList<>(List.of(new TrackCandidate(clusters.get_AHDCClusters()))));
        };
        set(engine, "trackFinder", finder);
        return engine;
    }

    /** An event with one hit per AHDC layer, on the wire nearest to a straight line from the origin, without an electron and without ATOF banks. */
    private HipoDataEvent event() {
        HipoDataEvent ev = TestEvent.get(DetectorType.ATOF);
        ev.removeBanks(ev.getBankList());
        DataBank run = ev.createBank("RUN::config", 1);
        run.setInt("run", 0, 23014);
        run.setFloat("solenoid", 0, -1);
        run.setFloat("torus", 0, 1);
        DataBank adc = ev.createBank("AHDC::adc", 1);
        DataBank hits = ev.createBank("AHDC::hits", LAYERS.length);
        for (int i = 0; i < LAYERS.length; i++) {
            var layer = ahdc.getSector(1).getSuperlayer(LAYERS[i] / 10).getLayer(LAYERS[i] % 10);
            double doca = 1e9;
            int wire = 0;
            for (int w = 1; w <= layer.getNumComponents(); w++) {
                var m = layer.getComponent(w).getLine().midpoint();
                double d = Math.hypot(m.x(), m.y()) * Math.abs(Math.IEEEremainder(Math.atan2(m.y(), m.x()) - PHI, 2 * Math.PI));
                if (d < doca) { doca = d; wire = w; }
            }
            hits.setShort("id", i, (short) (i + 1));
            hits.setByte("superlayer", i, (byte) (LAYERS[i] / 10));
            hits.setByte("layer", i, (byte) (LAYERS[i] % 10));
            hits.setInt("wire", i, wire);
            hits.setInt("adc", i, 500);
            hits.setDouble("doca", i, doca);
            hits.setDouble("time", i, 100);
            hits.setDouble("timeOverThreshold", i, 400);
        }
        ev.appendBanks(run, adc, hits);
        return ev;
    }

    /** Track finding runs in both cases; only the key takes the event on to the Kalman filter. */
    @Test
    public void kalmanFilterRunsOnlyWithTheKey() throws Exception {
        for (boolean tier1 : new boolean[] {false, true}) {
            AlertTier1.set(tier1);
            for (String key : new String[] {null, "false", "true"}) {
                String what = "hcTier1 " + tier1 + ", kfWithoutAtof " + key;
                HipoDataEvent ev = event();
                boolean on = "true".equals(key);
                assertEquals(what, on, engine(key, 0, 0).processDataEventUser(ev));
                assertTrue(what, ev.hasBank("AHDC::track"));
                assertEquals(what, on, ev.hasBank("AHDC::kftrack"));
                if (!on) continue;
                DataBank kf = ev.getBank("AHDC::kftrack");
                assertEquals(what, 1, kf.rows());
                double px = kf.getFloat("px", 0), py = kf.getFloat("py", 0);
                assertTrue(what, Double.isFinite(px) && Double.isFinite(py) && Math.hypot(px, py) > 0);
            }
        }
    }

    /** Beam position [mm] that the engine gave to the Kalman filter for its last event. */
    private static double[] beamOf(ALERTEngine engine) throws ReflectiveOperationException {
        var f = ALERTEngine.class.getDeclaredField("runConstants");
        f.setAccessible(true);
        Object constants = f.get(engine);
        var beam = constants.getClass().getDeclaredField("beam");
        beam.setAccessible(true);
        return (double[]) beam.get(constants);
    }

    /** With hcTier1 the Kalman filter uses the beam position of the CCDB, in cm there and in mm here; without it the beam is on the axis. */
    @Test
    public void beamPositionOfTheKalmanFilter() throws Exception {
        for (boolean tier1 : new boolean[] {false, true}) {
            AlertTier1.set(tier1);
            float[] x = new float[2];
            for (int i = 0; i < 2; i++) {
                ALERTEngine engine = engine("true", i == 0 ? 0.2 : 0, i == 0 ? -0.1 : 0);
                HipoDataEvent ev = event();
                assertTrue(engine.processDataEventUser(ev));
                assertArrayEquals(tier1 && i == 0 ? new double[] {2, -1} : new double[] {0, 0}, beamOf(engine), 1e-12);
                x[i] = ev.getBank("AHDC::kftrack").getFloat("x", 0);
            }
            assertEquals("the fit follows the beam position only with hcTier1", tier1, Math.abs(x[0] - x[1]) > 0.01);
        }
    }

    /** The beam offset table counts in data and not in simulation, also when both follow each other in one run. */
    @Test
    public void beamOffsetOnlyInData() throws Exception {
        AlertTier1.set(true);
        beamOffset = xy(-0.15, 0.05);
        ALERTEngine engine = engine("true", 0.05, 0);
        for (boolean simulation : new boolean[] {false, true, false}) {
            HipoDataEvent ev = event();
            if (simulation) ev.appendBank(ev.createBank("MC::Particle", 1));
            assertTrue(engine.processDataEventUser(ev));
            assertArrayEquals(simulation ? new double[] {0.5, 0} : new double[] {-1, 0.5}, beamOf(engine), 1e-12);
        }
    }

    /** The second pass gets the beam position of the CCDB in mm, with hcTier1 on and off. */
    @Test
    public void beamPositionOfTheSecondPass() throws Exception {
        for (boolean tier1 : new boolean[] {false, true}) {
            AlertTier1.set(tier1);
            ALERTEngine engine = engine("true", 0.2, -0.1);
            List<EventContext> seen = new ArrayList<>();
            set(engine, "secondPassOn", true);
            set(engine, "trackFinder", new Pass2TrackFinder(null) {
                @Override public TrackFinderResult findTracks(ArrayList<Hit> hits, List<AtofHitStub> atof, EventContext ctx) {
                    seen.add(ctx);
                    return TrackFinderResult.ok(new ArrayList<>());
                }
            });
            engine.processDataEventUser(event());
            assertEquals(1, seen.size());
            assertEquals(2, seen.get(0).beamX(), 1e-12);
            assertEquals(-1, seen.get(0).beamY(), 1e-12);
            assertArrayEquals("the Kalman filter keeps its own", tier1 ? new double[] {2, -1} : new double[] {0, 0}, beamOf(engine), 1e-12);
        }
    }

    @Test
    public void invalidValueStopsTheEngine() {
        ALERTEngine engine = new ALERTEngine() {
            @Override public String getEngineConfigString(String key) { return "kfWithoutAtof".equals(key) ? "maybe" : null; }
        };
        assertFalse(engine.init());
        assertTrue(engine.getFatal());
        assertFalse(engine.processDataEventUser(event()));
    }
}
