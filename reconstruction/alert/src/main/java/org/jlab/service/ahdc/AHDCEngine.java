package org.jlab.service.ahdc;

import org.jlab.clas.reco.ReconstructionEngine;
import org.jlab.io.base.DataBank;
import org.jlab.io.base.DataEvent;
import org.jlab.io.hipo.HipoDataSource;
import org.jlab.io.hipo.HipoDataSync;
import org.jlab.rec.ahdc.Banks.RecoBankWriter;
import org.jlab.rec.ahdc.Hit.Hit;
import org.jlab.rec.ahdc.Hit.HitReader;
import org.jlab.rec.alert.AlertTier1;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.jlab.detector.calib.utils.DatabaseConstantProvider;
import org.jlab.geom.detector.alert.AHDC.AlertDCDetector;
import org.jlab.geom.detector.alert.AHDC.AlertDCFactory;
import org.jlab.utils.groups.IndexedTable;
import org.jlab.detector.pulse.HipoExtractor;
import org.jlab.detector.pulse.ModeAHDC;

/** AHDCEngine reconstruction service.
 *
 *  Reads AHDC::adc, applies calibration, and writes calibrated AHDC::hits.
 *
 *  Track finding (preclustering, AI/CV track finders, DOCA refinement,
 *  helix fit) lives in ALERTEngine.
 */
public class AHDCEngine extends ReconstructionEngine {
    static final Logger LOGGER = Logger.getLogger(AHDCEngine.class.getName());

    private AlertDCDetector AHDCdet = null;
    private HipoExtractor ahdcExtractor = new ModeAHDC();

    // AHDC calibration tables (instance-level, refreshed on run change)
    private IndexedTable ahdcTimeOffsetsTable;
    private IndexedTable ahdcTimeToDistanceWireTable;
    private IndexedTable ahdcRawHitCutsTable;
    private IndexedTable ahdcAdcGainsTable;
    private IndexedTable ahdcTimeOverThresholdTable;
    private volatile IndexedTable ahdcStatusTable;
    private boolean statusApply = false;
    /** hcTier1 key of this engine, null before init(). */
    private Boolean tier1 = null;

    int Run = -1;

    public AHDCEngine() { super("ALERT", "ouillon", "1.0.1"); }

    public static String resolveVariation(ReconstructionEngine engine) {
        String variation = (engine != null && engine.getConstantsManager() != null)
                ? engine.getConstantsManager().getVariation() : null;
        if ((variation == null || variation.isBlank()) && engine != null) {
            variation = engine.getEngineConfigString("variation");
        }
        return (variation == null || variation.isBlank()) ? "default" : variation.trim();
    }

    /** Channel-status masking switch: the engine YAML key {@code useStatusTable}, off unless "true". */
    public static boolean useStatusTable(ReconstructionEngine engine) {
        return Boolean.parseBoolean(engine.getEngineConfigString("useStatusTable", "false"));
    }

    public static IndexedTable loadOptionalStatusTable(String tablePath, int nIndex, int run, String variation, String timestamp) {
        String var = (variation == null || variation.isBlank()) ? "default" : variation.trim();
        DatabaseConstantProvider cp = null;
        try {
            cp = new DatabaseConstantProvider(run, var, timestamp == null ? "" : timestamp.trim());
            IndexedTable t = cp.readTable(tablePath, nIndex);
            if (t != null && t.getRowCount() > 0) {
                return t;
            }
            return null;
        } catch (Exception e) {
            LOGGER.log(Level.FINE, "Optional CCDB table " + tablePath + " unavailable for run " + run + " variation " + var, e);
            return null;
        } finally {
            if (cp != null) {
                cp.disconnect();
            }
        }
    }

    /** Logs once per run change whether channel-status masking is active for a detector. */
    public static void logStatusTable(String detector, boolean apply, IndexedTable table, int run) {
        String state = !apply ? "masking off (useStatusTable is not true)"
                : table == null ? "status table not found, no masking"
                : "status table found with " + table.getRowCount() + " rows, masking active";
        LOGGER.info(detector + " channel status, run " + run + ": " + state);
    }

    @Override
    public void detectorChanged(int run) {
        DatabaseConstantProvider cp = new DatabaseConstantProvider(run, "default");
        cp.loadTable("/geometry/alert/ahdc/layer_alignment");
        cp.loadTable("/geometry/alert/ahdc/wire_alignment");
        AHDCdet = (new AlertDCFactory()).createDetectorCLAS(cp);
        ahdcStatusTable = statusApply
                ? loadOptionalStatusTable("/calibration/alert/ahdc/status", 3,
                        run, resolveVariation(this), getEngineConfigString("timestamp"))
                : null;
        logStatusTable("AHDC", statusApply, ahdcStatusTable, run);
    }

    @Override
    public boolean init() {

        tier1 = AlertTier1.configure(this.getEngineConfigString(AlertTier1.YAML_KEY));
        // the tier-1 switch selects the high-occupancy pulse extraction
        ahdcExtractor = AlertTier1.on() ? new ModeAHDC(true) : new ModeAHDC();

        Map<String, Integer> tableMap = new HashMap<>();
        tableMap.put("/calibration/alert/ahdc/time_offsets", 3);
        tableMap.put("/calibration/alert/ahdc/time_to_distance_wire", 3);
        tableMap.put("/calibration/alert/ahdc/raw_hit_cuts", 3);
        tableMap.put("/calibration/alert/ahdc/gains", 3);
        tableMap.put("/calibration/alert/ahdc/time_over_threshold", 3);

        requireConstants(tableMap);
        this.getConstantsManager().setVariation("default");
        this.registerOutputBank("AHDC::hits");

        statusApply = useStatusTable(this);

        return true;
    }

    @Override
    public boolean processDataEventUser(DataEvent event) {

        ahdcExtractor.update(30, null, event, "AHDC::wf", "AHDC::adc");

        if (event.hasBank("RUN::config")) {
            DataBank bank = event.getBank("RUN::config");
            int newRun = bank.getInt("run", 0);
            if (newRun <= 0) {
                LOGGER.warning("AHDCEngine:  got run <= 0 in RUN::config, skipping event.");
                return false;
            }
            if(Run != newRun) {
                ahdcTimeOffsetsTable        = this.getConstantsManager().getConstants(newRun, "/calibration/alert/ahdc/time_offsets");
                ahdcTimeToDistanceWireTable = this.getConstantsManager().getConstants(newRun, "/calibration/alert/ahdc/time_to_distance_wire");
                ahdcRawHitCutsTable         = this.getConstantsManager().getConstants(newRun, "/calibration/alert/ahdc/raw_hit_cuts");
                ahdcAdcGainsTable           = this.getConstantsManager().getConstants(newRun, "/calibration/alert/ahdc/gains");
                ahdcTimeOverThresholdTable  = this.getConstantsManager().getConstants(newRun, "/calibration/alert/ahdc/time_over_threshold");
                Run = newRun;
            }
        }

        if (event.hasBank("AHDC::adc")) {
            boolean simulation = event.hasBank("MC::Particle");
            HitReader hitReader = new HitReader(event, AHDCdet, simulation,
                    ahdcRawHitCutsTable, ahdcTimeOffsetsTable, ahdcTimeToDistanceWireTable,
                    ahdcTimeOverThresholdTable, ahdcAdcGainsTable, ahdcStatusTable);
            ArrayList<Hit> AHDC_Hits = hitReader.get_AHDCHits();

            RecoBankWriter writer = new RecoBankWriter();
            DataBank recoHitsBank = writer.fillAHDCHitsBank(event, AHDC_Hits);
            // rerunning on reconstructed input: replace, don't duplicate, an existing hits bank
            if (AlertTier1.on() && event.hasBank("AHDC::hits")) event.removeBank("AHDC::hits");
            if (recoHitsBank != null) event.appendBank(recoHitsBank);
        }
        return true;
    }

    public static void main(String[] args) {

        double starttime = System.nanoTime();

        int    nEvent     = 0;
        int    maxEvent   = 10;
        String inputFile  = "output1.hipo";
        String outputFile = "output.hipo";

        if (new File(outputFile).delete()) System.out.println("output.hipo is delete.");

        System.err.println(" \n[PROCESSING FILE] : " + inputFile);

        AHDCEngine en = new AHDCEngine();

        HipoDataSource reader = new HipoDataSource();

        en.init();

        reader.open(inputFile);
        HipoDataSync   writer = new HipoDataSync();
        writer.open(outputFile);

        while (reader.hasEvent() && nEvent < maxEvent) {
            nEvent++;
            DataEvent event = reader.getNextEvent();
            System.out.println("Event: " + nEvent);

            en.processDataEvent(event);
            writer.writeEvent(event);

        }
        writer.close();

        System.out.println("finished " + (System.nanoTime() - starttime) * Math.pow(10, -9));
    }
}
