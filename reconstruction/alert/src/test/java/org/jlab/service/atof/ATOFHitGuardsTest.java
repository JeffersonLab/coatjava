package org.jlab.service.atof;

import java.io.File;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jlab.io.base.DataBank;
import org.jlab.io.base.DataEvent;
import org.jlab.analysis.physics.TestEvent;
import org.jlab.detector.base.DetectorType;
import org.jlab.io.hipo.HipoDataEvent;
import org.jlab.rec.alert.AlertTier1;
import org.jlab.rec.atof.hit.ATOFHit;
import org.jlab.rec.atof.hit.BarHit;
import org.jlab.rec.atof.hit.HitFinder;
import org.jlab.service.alert.ALERTEngine;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import static org.junit.Assert.*;

/**
 * Unit tests for the ATOF Tier-1 hit guards.
 */
public class ATOFHitGuardsTest {

    // The tests assert tier-1 behaviour: the switch is on for the whole class and off afterwards
    @BeforeClass
    public static void setKey() {
        AlertTier1.set(true);
    }

    @AfterClass
    public static void restoreKey() {
        AlertTier1.set(false);
    }

    private static DataEvent emptyEvent() {
        if (System.getProperty("CLAS12DIR") == null) {
            if (new File("../../etc/bankdefs/hipo4").isDirectory()) {
                System.setProperty("CLAS12DIR", "../../");
            } else if (new File("etc/bankdefs/hipo4").isDirectory()) {
                System.setProperty("CLAS12DIR", ".");
            }
        }
        // the ATOF test event carries the full dictionary; drop its banks to start from an empty event
        HipoDataEvent ev = TestEvent.get(DetectorType.ATOF);
        ev.removeBanks(ev.getBankList());
        return ev;
    }

    /** Engine whose configuration keys come from a flat JSON object, as the YAML would set them. */
    private static ATOFEngine configuredEngine(String jsonConfig) {
        final Map<String, String> cfg = new HashMap<>();
        if (jsonConfig != null) {
            Matcher m = Pattern.compile("\"([^\"]+)\"\\s*:\\s*\"([^\"]*)\"").matcher(jsonConfig);
            while (m.find()) cfg.put(m.group(1), m.group(2));
        }
        return new ATOFEngine() {
            @Override
            public String getEngineConfigString(String key, String def) {
                return cfg.getOrDefault(key, def);
            }

            @Override
            public String getEngineConfigString(String key) {
                return cfg.get(key);
            }
        };
    }

    private static BarHit makeBarHit(Float startTime, double tUp, double tDown) {
        ATOFHit up = new ATOFHit() {
            @Override
            public Float getStartTime() {
                return startTime;
            }
        };
        up.setTime(tUp);
        ATOFHit down = new ATOFHit();
        down.setTime(tDown);
        BarHit bh = new BarHit();
        bh.setHitUp(up);
        bh.setHitDown(down);
        return bh;
    }

    @Test
    public void staleBanksClearedWithoutRecEvent() {
        DataEvent event = emptyEvent();
        DataBank runCfg = event.createBank("RUN::config", 1);
        runCfg.setInt("run", 0, 1);
        event.appendBank(runCfg);
        event.appendBank(event.createBank("ATOF::hits", 1));
        event.appendBank(event.createBank("ATOF::clusters", 1));

        assertTrue(event.hasBank("ATOF::hits"));
        assertTrue(event.hasBank("ATOF::clusters"));
        assertFalse(event.hasBank("REC::Event"));

        ATOFEngine engine = configuredEngine("{\"UseStartTime\":\"true\",\"hcTier1\":\"true\"}");
        assertTrue(engine.init());
        assertTrue(engine.processDataEventUser(event));

        assertFalse(event.hasBank("ATOF::hits"));
        assertFalse(event.hasBank("ATOF::clusters"));
    }

    @Test
    public void staleBanksClearedWithNegativeSentinelStartTime() {
        DataEvent event = emptyEvent();
        DataBank runCfg = event.createBank("RUN::config", 1);
        runCfg.setInt("run", 0, 1);
        event.appendBank(runCfg);
        DataBank recEvt = event.createBank("REC::Event", 1);
        recEvt.setFloat("startTime", 0, -1000.0f);
        event.appendBank(recEvt);
        DataBank tdc = event.createBank("ATOF::tdc", 1);
        tdc.setByte("sector", 0, (byte) 0);
        tdc.setByte("layer", 0, (byte) 0);
        tdc.setShort("component", 0, (short) 2);
        tdc.setByte("order", 0, (byte) 0);
        tdc.setInt("TDC", 0, 5000);
        tdc.setInt("ToT", 0, 600);
        event.appendBank(tdc);
        event.appendBank(event.createBank("ATOF::hits", 1));
        event.appendBank(event.createBank("ATOF::clusters", 1));

        ATOFEngine engine = configuredEngine("{\"UseStartTime\":\"true\",\"hcTier1\":\"true\"}");
        assertTrue(engine.init());
        assertTrue(engine.processDataEventUser(event));

        assertFalse(event.hasBank("ATOF::hits"));
        assertFalse(event.hasBank("ATOF::clusters"));
    }

    @Test
    public void hitFinderSkipsMissingTdcBank() {
        DataEvent event = emptyEvent();
        HitFinder hf = new HitFinder();
        hf.findHits(event, null, 90f, null, null, 1);
        assertTrue(hf.getWedgeHits().isEmpty());
        assertTrue(hf.getBarHits().isEmpty());
    }

    @Test
    public void barHitIsInTimeRules() {
        assertTrue(makeBarHit(null, 50.0, 50.0).isInTime());
        assertFalse(makeBarHit(-1000f, 0.0, 0.0).isInTime());
        assertFalse(makeBarHit(-1000f, 1090.0, 1090.0).isInTime());
        assertFalse(makeBarHit(0f, 0.0, 0.0).isInTime());
        assertFalse(makeBarHit(Float.NaN, 0.0, 0.0).isInTime());
        assertTrue(makeBarHit(90f, 7.0, 7.0).isInTime());
        assertFalse(makeBarHit(90f, 8.0, 8.0).isInTime());
        assertFalse(makeBarHit(90f, 17.5, 17.5).isInTime());
    }

    @Test
    public void wedgeTimeOriginAndSelection() {

        // Data with UseStartTime=true (the ATOF time has the start time subtracted): valid startTime returns 0.0 (no double-counting)
        DataEvent dataEvt = emptyEvent();
        DataBank rec = dataEvt.createBank("REC::Event", 1);
        rec.setFloat("startTime", 0, 88.5f);
        dataEvt.appendBank(rec);
        assertEquals(0.0, ALERTEngine.wedgeTimeOrigin(dataEvt, false, true), 1e-12);
        // UseStartTime: "false" leaves the start time in the hit times
        assertEquals(dataEvt.getBank("REC::Event").getFloat("startTime", 0), ALERTEngine.wedgeTimeOrigin(dataEvt, false, false), 1e-12);

        // Sentinel startTime (-1000) returns NaN
        DataEvent sentinelEvt = emptyEvent();
        DataBank recBad = sentinelEvt.createBank("REC::Event", 1);
        recBad.setFloat("startTime", 0, -1000.0f);
        sentinelEvt.appendBank(recBad);
        assertTrue(Double.isNaN(ALERTEngine.wedgeTimeOrigin(sentinelEvt, false, true)));

        // MC without REC::Event uses MC::Particle.vt
        DataEvent mcEvt = emptyEvent();
        DataBank mc = mcEvt.createBank("MC::Particle", 1);
        mc.setFloat("vt", 0, 0.25f);
        mcEvt.appendBank(mc);
        assertEquals(0.25, ALERTEngine.wedgeTimeOrigin(mcEvt, true, true), 1e-6);
        assertTrue(Double.isNaN(ALERTEngine.wedgeTimeOrigin(mcEvt, false, true)));

        // Wedge row selection picks closest in time within twinT, ignores outside twinT
        DataBank hits = dataEvt.createBank("ATOF::hits", 3);
        hits.setInt("sector", 0, 2);
        hits.setInt("layer", 0, 0);
        hits.setInt("component", 0, 4);
        hits.setFloat("time", 0, 12.0f);
        hits.setInt("sector", 1, 2);
        hits.setInt("layer", 1, 0);
        hits.setInt("component", 1, 4);
        hits.setFloat("time", 1, 1.35f);
        hits.setInt("sector", 2, 2);
        hits.setInt("layer", 2, 0);
        hits.setInt("component", 2, 5);
        hits.setFloat("time", 2, 1.80f);
        java.util.List<int[]> pred = Arrays.asList(new int[]{2, 0, 4}, new int[]{2, 0, 5});
        assertEquals(1, ALERTEngine.selectWedgeRow(hits, pred, 1.40, 2.0));
        assertEquals(-1, ALERTEngine.selectWedgeRow(hits, pred, 8.00, 2.0));
    }
}
