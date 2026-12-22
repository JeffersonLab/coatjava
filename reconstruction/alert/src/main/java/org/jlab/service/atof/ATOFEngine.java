package org.jlab.service.atof;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Logger;

import org.jlab.clas.reco.ReconstructionEngine;
import org.jlab.io.base.DataBank;
import org.jlab.io.base.DataEvent;

import org.jlab.detector.calib.utils.DatabaseConstantProvider;
import org.jlab.geom.base.Detector;
import org.jlab.geom.detector.alert.ATOF.AlertTOFFactory;
import org.jlab.io.hipo.HipoDataSource;
import org.jlab.rec.atof.banks.RecoBankWriter;
import org.jlab.rec.alert.AlertTier1;
import org.jlab.rec.atof.cluster.ATOFCluster;
import org.jlab.rec.atof.cluster.ClusterFinder;
import org.jlab.rec.atof.hit.ATOFHit;
import org.jlab.rec.atof.hit.BarHit;
import org.jlab.rec.atof.hit.HitFinder;
import org.jlab.rec.atof.hit.TimeWalk;
import org.jlab.utils.groups.IndexedTable;

/**
 * Service to return reconstructed ATOF hits and clusters
 *
 * @author npilleux
 *
 */
public class ATOFEngine extends ReconstructionEngine {

    public ATOFEngine() {
        super("ATOF", "pilleux", "1.0");
    }

    RecoBankWriter rbc;

    private Detector ATOF;
    private double b; //Magnetic field
    private boolean useStartTime = true;
    //Wedge time walk of the run, built from time_walk with the AlertTier1 key on (null = off)
    private TimeWalk timeWalk = null;
    static final Logger LOGGER = Logger.getLogger(ATOFEngine.class.getName());
    
    public void setB(double B) {
        this.b = B;
    }
    public double getB() {
        return b;
    }
    public void setATOF(Detector ATOF) {
        this.ATOF = ATOF;
    }
    public Detector getATOF() {
        return ATOF;
    }

    int Run = -1;

    // ATOF calibration tables (instance-level, refreshed on run change)
    private IndexedTable atofEffectiveVelocityTable;
    private IndexedTable atofTimeWalkTable;
    private IndexedTable atofAttenuationLengthTable;
    private IndexedTable atofTimeOffsetsTable;
    private volatile IndexedTable atofStatusTable;
    private boolean statusApply = false;
    /** hcTier1 key of this engine, null before init(). */
    private Boolean tier1 = null;
    private static volatile boolean startTimeSubtracted = true;

    /**
     * Whether the times of ATOF::hits have REC::Event.startTime subtracted: key UseStartTime of this engine, true by default.
     * It is also true when no ATOF engine runs in the process, e.g. with only the ALERT engine on a file that has ATOF::hits.
     */
    public static boolean isStartTimeSubtracted() {
        return startTimeSubtracted;
    }

    @Override
    public boolean processDataEventUser(DataEvent event) {

        if (getFatal() || !AlertTier1.agrees(this, tier1)) return false; // recon-util does not check getFatal()

        if (!event.hasBank("RUN::config")) {
            return true;
        }
        if (AlertTier1.on()) event.removeBanks("ATOF::hits", "ATOF::clusters");
        Float startTime = null;
        if(useStartTime)
        {
            //This assumes the FD reconstruction produced an event with good startTime
            //All start time handling could be moved as an EB-type step later
            if (!event.hasBank("REC::Event") || (AlertTier1.on() && event.getBank("REC::Event").rows() <= 0)) {
                LOGGER.finer("REC::Event bank could not be read in ATOF engine while requesting starttime");
                return true;
            }
            float st = event.getBank("REC::Event").getFloat("startTime", 0);
            if (AlertTier1.on() && (!Float.isFinite(st) || st <= 0f)) {
                LOGGER.finer("REC::Event startTime invalid/sentinel in ATOF engine while requesting starttime");
                return true;
            }
            //Deal with FT TODO : if(event.getBank("REC::Event").getFloat("startTime", 0)==-1000)
            startTime = st;
        }

        DataBank bank = event.getBank("RUN::config");

        int runNo = bank.getInt("run", 0);
        if (runNo <= 0) {
            System.err.println("ATOFEngine:  got run <= 0 in RUN::config, skipping event.");
            return false;
        }
        int newRun = runNo;
        if(Run!=newRun) {
            atofEffectiveVelocityTable = this.getConstantsManager().getConstants(newRun, "/calibration/alert/atof/effective_velocity");
            atofTimeWalkTable          = this.getConstantsManager().getConstants(newRun, "/calibration/alert/atof/time_walk");
            atofAttenuationLengthTable = this.getConstantsManager().getConstants(newRun, "/calibration/alert/atof/attenuation");
            atofTimeOffsetsTable       = this.getConstantsManager().getConstants(newRun, "/calibration/alert/atof/time_offsets");
            //A time_walk table without a node table (one row per channel) gives null: no walk
            timeWalk = AlertTier1.on() ? TimeWalk.fromTable(atofTimeWalkTable) : null;
            Run = newRun;
        }

        //Hit finder init
        HitFinder hitfinder = new HitFinder();
        hitfinder.findHits(event, ATOF, startTime, atofTimeOffsetsTable, atofEffectiveVelocityTable, Run, timeWalk, atofStatusTable);
        ArrayList<ATOFHit> WedgeHits = hitfinder.getWedgeHits();
        ArrayList<BarHit> BarHits = hitfinder.getBarHits();
        //Exit if hit lists are empty
        if (WedgeHits.isEmpty() && BarHits.isEmpty()) {
            //			System.out.println("No hits : ");
            //			event.show();
            return true;
        }
        
        ClusterFinder clusterFinder = new ClusterFinder();
        clusterFinder.makeClusters(event,hitfinder);
        ArrayList<ATOFCluster> Clusters = clusterFinder.getClusters();

        if (WedgeHits.size() != 0 || BarHits.size() != 0) {
            rbc.appendATOFBanks(event, WedgeHits, BarHits, Clusters);
        }
        return true;
    }

    @Override
    public void detectorChanged(int run) {
        AlertTOFFactory factory = new AlertTOFFactory();
        DatabaseConstantProvider cp = new DatabaseConstantProvider(run, "default");
        this.ATOF = factory.createDetectorCLAS(cp);
        atofStatusTable = org.jlab.service.ahdc.AHDCEngine.statusTable(this, "ATOF", "/calibration/alert/atof/status", 4, statusApply, run);
    }

    @Override
    public boolean init() {
        tier1 = AlertTier1.configure(this.getEngineConfigString(AlertTier1.YAML_KEY));
        rbc = new RecoBankWriter();

        Map<String, Integer> tableMap = new HashMap<>();
        tableMap.put("/calibration/alert/atof/effective_velocity", 3);
        tableMap.put("/calibration/alert/atof/time_walk", 4);
        tableMap.put("/calibration/alert/atof/attenuation", 3);
        tableMap.put("/calibration/alert/atof/time_offsets", 4);
        requireConstants(tableMap);
        this.getConstantsManager().setVariation("default");
        this.registerOutputBank("ATOF::hits", "ATOF::clusters");
        statusApply = org.jlab.service.ahdc.AHDCEngine.useStatusTable(this);
        String useStartTimeString = "UseStartTime";
        if(this.getEngineConfigString(useStartTimeString)!=null) {
            if ("true".equals(this.getEngineConfigString(useStartTimeString)))
                this.useStartTime = true;
            else if ("false".equals(this.getEngineConfigString(useStartTimeString)))
                this.useStartTime = false;
            else {LOGGER.severe("Invalid option parsed for ATOF UseStartTime"); setFatal(); return false;}
        }
        startTimeSubtracted = this.useStartTime;
        return true;
    }

    public static void main(String arg[]) {

    }
}
    

