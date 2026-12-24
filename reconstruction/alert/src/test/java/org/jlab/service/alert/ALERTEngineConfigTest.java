package org.jlab.service.alert;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.jlab.io.base.DataEvent;
import org.jlab.rec.ahdc.GlobalFit.GFitConfig;
import org.jlab.rec.ahdc.GlobalFit.GFitConstants;
import org.jlab.rec.alert.AlertTier1;
import org.junit.Test;

/** YAML keys of the ALERT global track fit. */
public class ALERTEngineConfigTest {

    private static ALERTEngine configured(Map<String, String> config, boolean[] ok) {
        ALERTEngine engine = new ALERTEngine();
        ok[0] = engine.readGfitConfig(config::get);
        return engine;
    }

    @Test
    public void gfitOffByDefault() {
        boolean[] ok = new boolean[1];
        ALERTEngine engine = configured(new HashMap<>(), ok);
        assertTrue(ok[0]);
        assertFalse(engine.isGfitOn());
        assertTrue(engine.isGfitRecovery());
        assertEquals(0, engine.getGfitMinHits());
        assertTrue(Double.isNaN(engine.getGfitWallUm()));
    }

    @Test
    public void gfitSwitchesParsed() {
        Map<String, String> config = new HashMap<>();
        config.put("gfit", "true");
        config.put("gfitRecovery", "false");
        boolean[] ok = new boolean[1];
        ALERTEngine engine = configured(config, ok);
        assertTrue(ok[0]);
        assertTrue(engine.isGfitOn());
        assertFalse(engine.isGfitRecovery());
    }

    @Test
    public void gfitBadValue() {
        for (String key : new String[] {"gfit", "gfitRecovery", "useBeamOffsetTable"}) {
            Map<String, String> config = new HashMap<>();
            config.put(key, "maybe");
            boolean[] ok = new boolean[1];
            configured(config, ok);
            assertFalse(key, ok[0]);
        }
    }

    @Test
    public void beamOffsetIsOptIn() {
        boolean[] ok = new boolean[1];
        assertFalse(configured(new HashMap<>(), ok).isBeamOffsetOn());
        assertTrue(ok[0]);
        assertFalse(configured(Map.of("useBeamOffsetTable", "false"), ok).isBeamOffsetOn());
        assertTrue(configured(Map.of("useBeamOffsetTable", "true"), ok).isBeamOffsetOn());
        assertTrue(ok[0]);
    }

    @Test
    public void secondPassIsOptIn() {
        boolean[] ok = new boolean[1];
        assertFalse(configured(new HashMap<>(), ok).isSecondPassOn());
        assertTrue(ok[0]);
        assertFalse(configured(Map.of("secondPass", "false"), ok).isSecondPassOn());
        assertTrue(configured(Map.of("secondPass", "true"), ok).isSecondPassOn());
        assertTrue(ok[0]);
        configured(Map.of("secondPass", "maybe"), ok);
        assertFalse(ok[0]);
    }

    @Test
    public void gfitMinHitsValues() {
        boolean[] ok = new boolean[1];
        Map<String, String> config = new HashMap<>();
        config.put("gfitMinHits", " 5 ");
        ALERTEngine engine = configured(config, ok);
        assertTrue(ok[0]);
        assertEquals(5, engine.getGfitMinHits());
        for (String b : new String[] {"-1", "1.5", "abc", ""}) {
            Map<String, String> bad = new HashMap<>();
            bad.put("gfitMinHits", b);
            configured(bad, ok);
            assertFalse(b, ok[0]);
        }
    }

    @Test
    public void gfitWallUmValues() {
        boolean[] ok = new boolean[1];
        ALERTEngine absent = configured(new HashMap<>(), ok);
        assertTrue(ok[0]);
        assertTrue(Double.isNaN(absent.getGfitWallUm()));
        Map<String, String> config = new HashMap<>();
        config.put("gfitWallUm", " 55 ");
        ALERTEngine engine = configured(config, ok);
        assertTrue(ok[0]);
        assertEquals(55.0, engine.getGfitWallUm(), 0.0);
        // no key leaves the wall of the configuration unchanged
        GFitEngineAdapter off = new GFitEngineAdapter(true, GFitConfig.Regime.HIGH, 0, Double.NaN);
        assertEquals(GFitConfig.stockDefault().wallUm(), off.fitConfig().wallUm(), 0.0);
        GFitEngineAdapter on = new GFitEngineAdapter(true, GFitConfig.Regime.HIGH, 0, 55.0);
        assertEquals(55.0, on.fitConfig().wallUm(), 0.0);
        for (String b : new String[] {"-1", "1000", "abc", "NaN", "off"}) {
            Map<String, String> bad = new HashMap<>();
            bad.put("gfitWallUm", b);
            configured(bad, ok);
            assertFalse(b, ok[0]);
        }
    }

    /** a wrong value stops the engine: the framework does not look at what init() returns. */
    @Test
    public void invalidValueStopsTheEngine() {
        ALERTEngine engine = new ALERTEngine() {
            @Override
            public String getEngineConfigString(String key) { return "gfit".equals(key) ? "yes" : null; }
        };
        try {
            assertFalse(engine.init());
            assertTrue(engine.getFatal());
            assertFalse(engine.processDataEventUser(allBanks()));
        } finally {
            AlertTier1.set(false);
        }
    }

    /** the master key picks the fit configuration: high-rate when on, the stock fit when off. */
    @Test
    public void fitConfigFollowsMasterKey() {
        try {
            AlertTier1.set(true);
            GFitConfig on = GFitEngineAdapter.config(GFitConfig.Regime.AUTO);
            assertEquals(GFitConfig.highRateDefault().errScale(), on.errScale(), 0.0);
            assertEquals(GFitConfig.lowRateDefault().errScale(), GFitEngineAdapter.config(GFitConfig.Regime.LOW).errScale(), 0.0);
            AlertTier1.set(false);
            GFitConfig off = GFitEngineAdapter.config(GFitConfig.Regime.AUTO);
            assertEquals(GFitConfig.stockDefault().errScale(), off.errScale(), 0.0);
        } finally {
            AlertTier1.set(false);
        }
    }

    /** the recovery adds the two AHDC time tables to the beam position and the two new ATOF tables of the fit. */
    @Test
    public void requiredTablesFollowRecovery() {
        GFitEngineAdapter withRecovery = new GFitEngineAdapter(true, GFitConfig.Regime.HIGH, 0, Double.NaN);
        GFitEngineAdapter noRecovery = new GFitEngineAdapter(false, GFitConfig.Regime.HIGH, 0, Double.NaN);
        Map<String, Integer> with = withRecovery.requiredTables();
        Map<String, Integer> without = noRecovery.requiredTables();
        assertEquals(3, with.size());
        assertEquals(1, without.size());
        assertTrue(with.containsKey("/calibration/alert/ahdc/time_offsets"));
        assertFalse(without.containsKey("/calibration/alert/ahdc/time_to_distance_wire"));
        assertTrue(without.containsKey("/geometry/beam/position"));
    }

    /**
     * the engine requires (requireConstants) only the tables of the official CCDB: the two new ATOF tables and the beam offset are not in it and are read
     * through the tolerant loader instead, so a CCDB without them cannot halt the engine.
     */
    @Test
    public void onlyOfficialTablesAreRequiredFromTheConstantsManager() {
        assertEquals(Set.of("/calibration/alert/atof/gfit_position", "/calibration/alert/atof/gfit_bar_z",
            "/geometry/alert/ahdc/beam_offset"), GFitEngineAdapter.NEW_TABLES);
        Map<String, Integer> with = new GFitEngineAdapter(true, GFitConfig.Regime.HIGH, 0, Double.NaN).officialTables();
        Map<String, Integer> without = new GFitEngineAdapter(false, GFitConfig.Regime.HIGH, 0, Double.NaN).officialTables();
        assertEquals(Set.of("/geometry/beam/position", "/calibration/alert/ahdc/time_offsets",
            "/calibration/alert/ahdc/time_to_distance_wire"), with.keySet());
        assertEquals(Set.of("/geometry/beam/position"), without.keySet());
        for (String name : GFitEngineAdapter.NEW_TABLES) assertFalse(name, with.containsKey(name));
        assertEquals(Integer.valueOf(GFitConstants.DEPTH), without.get("/geometry/beam/position"));
    }

    private static DataEvent allBanks() {
        if (System.getProperty("CLAS12DIR") == null) System.setProperty("CLAS12DIR", "../../");
        org.jlab.io.hipo.HipoDataEvent ev = org.jlab.analysis.physics.TestEvent.get(org.jlab.detector.base.DetectorType.ATOF);
        ev.removeBanks(ev.getBankList());
        ev.appendBank(ev.createBank("AHDC::gtrack", 1));
        return ev;
    }

    /** AHDC::gtrack is registered as an output bank only with gfit on: dropBanks removes exactly the registered ones. */
    @Test
    public void gtrackRegisteredOnlyWithGfit() {
        for (String gfit : new String[] {"false", "true"}) {
            Map<String, String> config = new HashMap<>();
            config.put("gfit", gfit);
            boolean[] ok = new boolean[1];
            ALERTEngine engine = configured(config, ok);
            assertTrue(gfit, ok[0]);
            DataEvent ev = allBanks();
            engine.dropBanks(ev);
            assertEquals(gfit, "false".equals(gfit), ev.hasBank("AHDC::gtrack"));
        }
    }
}
