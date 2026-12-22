package org.jlab.service.alert;

import static org.junit.Assert.*;

import cnuphys.magfield.CompositeField;
import cnuphys.magfield.MagneticFields;
import cnuphys.magfield.RotatedCompositeField;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jlab.analysis.physics.TestEvent;
import org.jlab.clas.swimtools.Swimmer;
import org.jlab.detector.base.DetectorType;
import org.jlab.detector.calib.utils.ConstantsManager;
import org.jlab.geom.base.ConstantProvider;
import org.jlab.geom.detector.alert.AHDC.AlertDCDetector;
import org.jlab.geom.detector.alert.AHDC.AlertDCFactory;
import org.jlab.geom.detector.alert.ATOF.AlertTOFFactory;
import org.jlab.io.base.DataBank;
import org.jlab.io.hipo.HipoDataEvent;
import org.jlab.rec.ahdc.AHDCCluster.AHDCClusterFinder;
import org.jlab.rec.ahdc.PreCluster.PreClusterFinder;
import org.jlab.rec.alert.AlertTier1;
import org.jlab.rec.alert.Track.TrackCandidate;
import org.jlab.rec.alert.TrackFinding.TrackFinder;
import org.jlab.rec.alert.TrackFinding.TrackFinderResult;
import org.jlab.rec.alert.banks.RecoBankWriter;
import org.jlab.utils.groups.IndexedTable;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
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

    /** No field maps in unit tests: the projection to the ATOF then sees no field, the Kalman filter has its own. */
    @Before
    public void emptyField() throws ReflectiveOperationException {
        set(MagneticFields.getInstance(), "_compositeField", new CompositeField());
        set(MagneticFields.getInstance(), "_rotatedCompositeField", new RotatedCompositeField());
    }

    @After
    public void restore() throws ReflectiveOperationException {
        AlertTier1.set(false);
        set(MagneticFields.getInstance(), "_compositeField", null);
        set(MagneticFields.getInstance(), "_rotatedCompositeField", null);
        Swimmer.put(Thread.currentThread(), null);
    }

    private static void set(Object target, String field, Object value) throws ReflectiveOperationException {
        var f = (target instanceof ALERTEngine ? ALERTEngine.class : target.getClass()).getDeclaredField(field);
        f.setAccessible(true);
        f.set(target, value);
    }

    /** An engine without init(), which needs the CCDB and the networks: unit gains, and a finder that puts all hits on one track. */
    private ALERTEngine engine(String kfWithoutAtof) throws ReflectiveOperationException {
        IndexedTable gains = new IndexedTable(3, "gainCorr/D");
        for (int l : LAYERS) for (int w = 1; w <= 99; w++) {
            gains.addEntry(1, l, w);
            gains.setDoubleValue(1.0, "gainCorr", 1, l, w);
        }
        IndexedTable beam = new IndexedTable(3, "x_offset/D:y_offset/D");
        beam.addEntry(0, 0, 0);
        ConstantsManager constants = new ConstantsManager() {
            @Override public IndexedTable getConstants(int run, String table) { return table.endsWith("gains") ? gains : beam; }
        };
        ALERTEngine engine = new ALERTEngine() {
            @Override public ConstantsManager getConstantsManager() { return constants; }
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

    /** An event with one hit per AHDC layer, on the wire nearest to a straight line from the origin, an electron and no ATOF bank. */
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
                assertEquals(what, on, engine(key).processDataEventUser(ev));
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
