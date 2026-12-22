package org.jlab.service.alert;

import ai.djl.translate.TranslateException;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.Iterator;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

import org.jlab.clas.reco.ReconstructionEngine;
import org.jlab.clas.swimtools.Swim;
import org.jlab.service.atof.ATOFEngine;
import org.jlab.rec.alert.AlertTier1;
import org.jlab.detector.calib.utils.DatabaseConstantProvider;
import org.jlab.utils.groups.IndexedTable;
import org.jlab.geom.detector.alert.ATOF.AlertTOFDetector;
import org.jlab.geom.detector.alert.ATOF.AlertTOFFactory;
import org.jlab.io.base.DataBank;
import org.jlab.io.base.DataEvent;
import org.jlab.io.hipo.HipoDataSource;
import org.jlab.io.hipo.HipoDataSync;
import org.jlab.service.ahdc.AHDCEngine;
import org.jlab.rec.alert.TrackMatchingAI.ModelTrackMatching;
import org.jlab.rec.alert.AIPID.ModelPrePID;
import org.jlab.rec.alert.AIPID.ModelPostPID;
import org.jlab.rec.alert.banks.RecoBankWriter;
import org.jlab.rec.alert.projections.TrackProjector;
import org.jlab.rec.atof.hit.ATOFHit;
import org.jlab.rec.alert.AI.InterCluster;
import org.jlab.rec.ahdc.AHDCCluster.AHDCCluster;
import org.jlab.rec.ahdc.DocaCluster.DocaCluster;
import org.jlab.rec.ahdc.DocaCluster.DocaClusterRefiner;
import org.jlab.rec.ahdc.HelixFit.HelixFitJava;
import org.jlab.rec.ahdc.GlobalFit.CcdbConstants;
import org.jlab.rec.ahdc.GlobalFit.GFitConfig;
import org.jlab.rec.ahdc.GlobalFit.GFitConstants;
import org.jlab.rec.ahdc.KalmanFilter.KalmanFilter;
import org.jlab.rec.ahdc.KalmanFilter.RadialKFHit;
import org.jlab.rec.ahdc.TrackFindingMode;
import org.jlab.rec.ahdc.PreCluster.PreCluster;
import org.jlab.rec.ahdc.PreCluster.PreClusterFinder;
import org.jlab.rec.ahdc.Hit.Hit;
import org.jlab.rec.alert.TrackFinding.AITrackFinder;
import org.jlab.rec.alert.TrackFinding.DistanceTrackFinder;
import org.jlab.rec.alert.TrackFinding.GNNTrackFinder;
import org.jlab.rec.alert.TrackFinding.HoughTrackFinder;
import org.jlab.rec.alert.TrackFinding.Pass2TrackFinder;
import org.jlab.rec.alert.TrackFinding.pass2.EventContext;
import org.jlab.rec.alert.TrackFinding.TrackFinder;
import org.jlab.rec.alert.TrackFinding.TrackFinderResult;
import org.jlab.geom.detector.alert.AHDC.AlertDCDetector;
import org.jlab.geom.detector.alert.AHDC.AlertDCFactory;
import org.jlab.rec.alert.Track.AtofHitStub;
import org.jlab.rec.alert.Track.Track;
import org.jlab.rec.alert.Track.TrackCandidate;
import org.apache.commons.math3.linear.Array2DRowRealMatrix;
import org.apache.commons.math3.linear.RealMatrix;
import org.jlab.clas.pdg.PDGDatabase;
import org.jlab.clas.pdg.PDGParticle;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;



import ai.djl.util.Pair;
import org.jlab.rec.alert.AIPID.PrePIDResult;
import org.jlab.rec.alert.AIPID.PIDResult;


/**
 * <h1>ALERTEngine reconstruction service.</h1>
 *
 * <h2>YAML configuration</h2>
 *
 * All settings the engine reads from the reconstruction YAML, shown with their
 * default values:
 *
 * <pre>{@code
 * services:
 *   - class: org.jlab.service.alert.ALERTEngine
 *     name: ALERT
 *
 * configuration:
 *   services:
 *     ALERT:
 *       Mode: "AI_GNN"   # track-finding strategy; see TrackFindingMode
 *                        # (AI_MLP | CV_Distance | CV_Hough | AI_GNN)
 *       kfWithoutAtof: "false"   # run the Kalman filter also for events without the bank ATOF::tdc
 *       gfit: "false"          # event-level global track fit, writes AHDC::gtrack
 *       gfitRecovery: "true"   # hit recovery after the fit (only with gfit)
 *       # gfitMinHits: "5"     # optional: fit only tracks with at least this many fit hits (only with gfit); absent = all tracks
 *       # gfitWallUm: "55"     # optional: target wall [um] of the fit, a number in [0, 1000); absent = the default wall
 *       useBeamOffsetTable: "false"   # add the ALERT beam offset of CCDB to the beam position in data (only with hcTier1, gfit or secondPass)
 *       secondPass: "false"    # second AHDC track-finding pass (only with Mode AI_GNN), writes AHDC::trackq
 * }</pre>
 *
 * The switches {@code gfit}, {@code gfitRecovery}, {@code useBeamOffsetTable} and {@code secondPass} accept only "true" or "false", {@code gfitMinHits} a non-negative integer and
 * {@code gfitWallUm} a number in [0, 1000); any other value
 * stops the engine. Quote every value: a number without quotes aborts the reading of the YAML configuration. With {@code gfit} off the engine
 * output is unchanged and nothing of the fit is loaded. With it on, the fit runs after the second Kalman-filter pass and needs
 * the CCDB table /geometry/beam/position (plus /calibration/alert/ahdc/time_offsets and
 * time_to_distance_wire with recovery), which are required through {@code requireConstants}. The optional tables
 * /calibration/alert/atof/gfit_position and gfit_bar_z are read once per run through the failure-tolerant
 * {@link AHDCEngine#loadOptionalStatusTable} loader, with one log line each; a table that cannot be read stops the engine. Without gfit_position the fit has no
 * ATOF term, which is a WARNING and flag 8192 in AHDC::gtrack because the momentum is then worse than that of the Kalman filter,
 * without gfit_bar_z the bar recalibration is neutral (offset 0, scale 1), and the fit still runs. A track with fewer than {@code gfitMinHits} fit hits is not fitted:
 * its AHDC::gtrack row has status 5, flag 4096 and the Kalman-filter state. With the master key on, the fit uses the
 * high-rate configuration, or the low-rate one while the running mean of ATOF wedges per event is below 14; the mean counts the
 * events with tracks of the run processed so far, so the choice depends on the processing order. With the
 * key off it is the stock fit. The fit is for protons only, with the energy loss of a hydrogen gas target. With {@code useStatusTable: "true"}
 * in the global section, the recovery also leaves out the AHDC channels that the status table masks.
 *
 * The master key {@code hcTier1: "true"} (global section of the YAML, see {@link AlertTier1}; off by default) turns on the
 * high-occupancy reconstruction changes of this engine: the beam position of the run in the Kalman filter (CCDB table
 * /geometry/beam/position), the ATOF wedge selected nearest in time to the predicted flight time,
 * the hit cleaning in units of the hit error, and guards for events without ATOF::hits. With the key off the output is unchanged.
 *
 * With {@code kfWithoutAtof: "true"} an event without the bank ATOF::tdc also goes on to the Kalman filter, with the AHDC hits alone.
 * It is then written like every other fitted event: AHDC::hits keeps only the hits on tracks, and the ATOF projection banks are filled.
 * With {@code gfit} the global fit runs for it too; with {@code hcTier1} it counts as 0 wedges in the running mean that selects the fit configuration.
 * By default (off) such an event stops after track finding and gets no AHDC::kftrack. The key accepts only "true" or "false"; any other
 * value stops the engine.
 *
 * With {@code useBeamOffsetTable: "true"} the optional CCDB table /geometry/alert/ahdc/beam_offset (cm, x_offset and y_offset at
 * index 0, 0, 0) is added to /geometry/beam/position, which gives the beam line in the AHDC frame, wherever this engine uses the
 * beam position: in the Kalman filter with {@code hcTier1}, in the global fit with {@code gfit} and in the second pass with
 * {@code secondPass}. The helix fit that fills AHDC::track does not use it. The offset is not added in simulation, which has the AHDC at its nominal position. No other detector reads the table. Without it the offset is zero and a WARNING is logged at the run change. With the key off the table is not read.
 *
 * With {@code secondPass: "true"} and {@code Mode: "AI_GNN"} a second track finder (a helix search through the beam line)
 * runs after the GNN on the AHDC hits no GNN track uses; the Hough fallback of {@code hcTier1} then runs only if the event
 * still has no track. It needs the CCDB table /geometry/beam/position and writes AHDC::trackq. With any other mode the key
 * has no effect and {@link #init()} logs a WARNING. With the key off the output is unchanged.
 *
 * @author  Whit Armstrong
 * @author  Noemie Pilleux
 * @author  Mathieu Ouillon
 * @since   2025-04-03
 */
public class ALERTEngine extends ReconstructionEngine {

    /**
     * ALERT Engine output bank writer.
     * 
     * @see RecoBankWriter
     *
     * <h3>Output banks</h3>
     * <ul>
     * <li> Track Projection @see TrackProjector</li>
     * </ul>
     *
     */
    private RecoBankWriter rbc;
    static final Logger LOGGER = Logger.getLogger(ALERTEngine.class.getName());
    private AlertTOFDetector ATOF; // ALERT ATOF detector
    private AlertDCDetector AHDC; // ALERT AHDC detector

    /** constants of the run being processed, replaced as a whole; see {@link #runConstants}. */
    private volatile RunConstants runConstants;
    /** hcTier1 key of this engine, null before init(). */
    private Boolean tier1 = null;

    private double b; //Magnetic field

    private ModelTrackMatching modelTrackMatching;
    private ModelPrePID modelPrePID;
    private ModelPostPID modelPostPID;

    // AHDC track-finding strategy (driven by ALERT.Mode YAML key)
    private TrackFinder trackFinder;
    private final org.jlab.rec.ahdc.Banks.RecoBankWriter ahdcWriter = new org.jlab.rec.ahdc.Banks.RecoBankWriter();

    /** CCDB table of the beam position (cm, column x_offset and y_offset). */
    private static final String BEAM_TABLE = "/geometry/beam/position";

    /** half-width [ns] of the window around the predicted flight time for the ATOF wedge selection (Tier-1). */
    private static final double WEDGE_TIME_WINDOW = 2.0;
    /** the residual of a hit above this many times its doca error removes it from the track (Tier-1). */
    private static final double HITCLEAN_NSIG = 3.0;
    /** a track keeps at least this many AHDC hits in the Tier-1 hit cleaning. */
    private static final int HITCLEAN_MIN_HITS = 4;
    /** proton mass [MeV] for the ATOF predicted flight time (Tier-1). */
    private static final double PROTON_MASS_MEV = 938.272;
    /** speed of light [mm/ns] (path in mm, time in ns). */
    private static final double SPEED_OF_LIGHT_MM_NS = 299.792458;
    /** ATOF wedge resolution of the Tier-1 wedge hit: radial width [mm], azimuthal width [deg] and z length [mm]; uniform, variance = width^2 / 12. */
    private static final double ATOF_WEDGE_DR_MM = 20;
    private static final double ATOF_WEDGE_DPHI_DEG = 6;
    private static final double ATOF_WEDGE_DZ_MM = 27.7;

    /** Constants of one run; immutable, so an event uses the ones of its own run also when the run changes in another thread. */
    private static final class RunConstants {
        final int run;
        final boolean simulation;
        final IndexedTable ahdcGains;
        /** beam position {x, y} [mm] of the Kalman filter, (0, 0) unless Tier-1 reads the CCDB table. */
        final double[] beam;
        /** beam position {x, y} [mm] of the second pass, (0, 0) unless secondPass reads the CCDB table. */
        final double[] secondPassBeam;
        /** AHDC channel status for the hit recovery of the global fit, null without masking. */
        final IndexedTable ahdcStatus;

        RunConstants(int run, boolean simulation, IndexedTable ahdcGains, double[] beam, double[] secondPassBeam, IndexedTable ahdcStatus) {
            this.run = run;
            this.simulation = simulation;
            this.ahdcGains = ahdcGains;
            this.beam = beam;
            this.secondPassBeam = secondPassBeam;
            this.ahdcStatus = ahdcStatus;
        }
    }

    /** Constants of the run; at a run change one thread reads them and the others wait. */
    private RunConstants runConstants(int newRun, boolean simulation) {
        RunConstants c = runConstants;
        if (c != null && c.run == newRun && c.simulation == simulation) return c;
        synchronized (this) {
            c = runConstants;
            if (c != null && c.run == newRun && c.simulation == simulation) return c;
            IndexedTable gains = this.getConstantsManager().getConstants(newRun, "/calibration/alert/ahdc/gains");
            double[] beam = {0.0, 0.0};
            if (AlertTier1.on() || secondPassOn) {
                try {
                    beam = new CcdbConstants(this::gfitTable).beamXY(newRun, simulation);
                } catch (RuntimeException e) {
                    LOGGER.warning("beam table missing for run " + newRun + ", beam of the AHDC tracking at the origin: " + e);
                }
            }
            IndexedTable status = gfitOn && gfitRecovery && AHDCEngine.useStatusTable(this)
                    ? AHDCEngine.statusTable(this, "AHDC (global fit)", "/calibration/alert/ahdc/status", 3, true, newRun) : null;
            c = new RunConstants(newRun, simulation, gains, AlertTier1.on() ? beam : new double[] {0.0, 0.0}, beam, status);
            runConstants = c;
            return c;
        }
    }

    /** run the Kalman filter also for events without ATOF::tdc (YAML kfWithoutAtof). */
    private boolean kfWithoutAtof = false;

    /**
     * Read the kfWithoutAtof YAML key.
     * @return false if it holds anything other than "true" or "false"
     */
    boolean readKfConfig(Function<String, String> config) {
        Boolean noAtof = readSwitch(config, "kfWithoutAtof", false);
        if (noAtof == null) return false;
        kfWithoutAtof = noAtof;
        return true;
    }

    // Global track fit switches (ALERT.gfit* YAML keys)
    private boolean gfitOn = false;
    private boolean gfitRecovery = true;
    /** fit only tracks with at least this many fit hits (YAML gfitMinHits), 0 = off. */
    private int gfitMinHits = 0;
    /** target wall override [um] (YAML gfitWallUm), NaN = the default wall of the fit. */
    private double gfitWallUm = Double.NaN;

    /** add the ALERT beam offset table to the beam position (YAML useBeamOffsetTable). */
    private boolean beamOffsetOn = false;

    /** second AHDC track-finding pass (YAML secondPass). */
    private boolean secondPassOn = false;

    /** global track fit, constructed in init() only when gfit is on. */
    private GFitEngineAdapter gfit;

    /** run of {@link #gfitNewTables}. */
    private int gfitNewTablesRun = 0;
    /** per-run cache of the tables of {@link GFitEngineAdapter#NEW_TABLES} (null = not in CCDB), cleared on a run change. */
    private final Map<String, IndexedTable> gfitNewTables = new HashMap<>();

    /**
     * A table of the fit: the tables of {@link GFitEngineAdapter#NEW_TABLES} are not in the official CCDB and come through the
     * tolerant loader (read once per run, null when missing), the others from the constants manager. The Kalman filter takes its
     * beam position from here too. The beam offset is null, and not read, unless useBeamOffsetTable is on.
     */
    IndexedTable gfitTable(int run, String name) {
        if (name.equals(CcdbConstants.BEAM_OFFSET) && !beamOffsetOn) return null;
        if (!GFitEngineAdapter.NEW_TABLES.contains(name)) return this.getConstantsManager().getConstants(run, name);
        synchronized (gfitNewTables) {
            if (run != gfitNewTablesRun) {
                gfitNewTables.clear();
                gfitNewTablesRun = run;
            }
            if (!gfitNewTables.containsKey(name)) {
                IndexedTable t;
                try {
                    t = AHDCEngine.loadOptionalStatusTable(name, GFitConstants.DEPTH, run,
                            AHDCEngine.resolveVariation(this), getEngineConfigString("timestamp"));
                } catch (IllegalStateException e) {
                    LOGGER.log(Level.SEVERE, "ALERT global fit table " + name + ", run " + run + " could not be read, engine stopped", e);
                    setFatal();
                    throw e;
                }
                boolean noTerm = name.equals(CcdbConstants.ATOF_POSITION) && (t == null || !t.hasEntry(0, 0, 0));
                if (name.equals(CcdbConstants.BEAM_OFFSET)) logBeamOffset(run, t);
                else LOGGER.log(noTerm ? Level.WARNING : Level.INFO, "ALERT global fit table " + name + ", run " + run + ": " + (t != null
                        ? "found with " + t.getRowCount() + " rows" + (noTerm ? " but without row (0, 0, 0), no ATOF term in the fit" : "")
                        : noTerm ? "not available, no ATOF term in the fit"
                        : "not available, neutral bar z recalibration (offset 0, scale 1)"));
                gfitNewTables.put(name, t);
            }
            return gfitNewTables.get(name);
        }
    }

    private static void logBeamOffset(int run, IndexedTable t) {
        if (t == null || !t.hasEntry(0, 0, 0)) LOGGER.warning("ALERT beam offset table " + CcdbConstants.BEAM_OFFSET + ", run " + run
                + ": not available, no offset added to " + BEAM_TABLE + " (useBeamOffsetTable is true)");
        else LOGGER.info("ALERT beam offset table " + CcdbConstants.BEAM_OFFSET + ", run " + run + ": (" + t.getDoubleValue("x_offset", 0, 0, 0)
                + ", " + t.getDoubleValue("y_offset", 0, 0, 0) + ") cm added to " + BEAM_TABLE + " in ALERT");
    }

    boolean isBeamOffsetOn() { return beamOffsetOn; }
    boolean isGfitOn() { return gfitOn; }
    boolean isSecondPassOn() { return secondPassOn; }
    boolean isGfitRecovery() { return gfitRecovery; }
    int getGfitMinHits() { return gfitMinHits; }
    double getGfitWallUm() { return gfitWallUm; }

    /**
     * Read the gfit*, useBeamOffsetTable and secondPass YAML keys and register AHDC::gtrack when gfit is on.
     * @return false if a switch holds anything other than "true" or "false", gfitMinHits is not a non-negative
     *         integer or gfitWallUm not a number in [0, 1000)
     */
    boolean readGfitConfig() {
        return readGfitConfig(this::getEngineConfigString);
    }

    boolean readGfitConfig(Function<String, String> config) {
        Boolean on = readSwitch(config, "gfit", false);
        Boolean recovery = readSwitch(config, "gfitRecovery", true);
        Boolean beamOffset = readSwitch(config, "useBeamOffsetTable", false);
        Boolean secondPass = readSwitch(config, "secondPass", false);
        int minHits = readCount(config, "gfitMinHits");
        String wallStr = config.apply("gfitWallUm");
        double wallUm = Double.NaN;
        boolean wallOk = true;
        if (wallStr != null) {
            try {
                wallUm = Double.parseDouble(wallStr.trim());
            } catch (NumberFormatException ignored) {
                wallUm = -1.0;
            }
            if (!(Double.isFinite(wallUm) && wallUm >= 0.0 && wallUm < 1000.0)) {
                LOGGER.severe("Invalid option parsed for ALERT gfitWallUm: " + wallStr);
                wallOk = false;
            }
        }
        if (on == null || recovery == null || beamOffset == null || secondPass == null || minHits < 0 || !wallOk) return false;
        gfitOn = on;
        gfitRecovery = recovery;
        beamOffsetOn = beamOffset;
        secondPassOn = secondPass;
        gfitMinHits = minHits;
        gfitWallUm = wallUm;
        if (gfitOn) this.registerOutputBank("AHDC::gtrack");
        return true;
    }

    /** Parse a "true"/"false" YAML switch; absent keeps the default, anything else is an error. */
    private static Boolean readSwitch(Function<String, String> config, String key, boolean def) {
        String v = config.apply(key);
        if (v == null) return def;
        if ("true".equals(v)) return Boolean.TRUE;
        if ("false".equals(v)) return Boolean.FALSE;
        LOGGER.severe("Invalid option parsed for ALERT " + key + ": " + v);
        return null;
    }

    /** Parse a non-negative integer YAML key; absent is 0 (off), anything else is an error (-1). */
    private static int readCount(Function<String, String> config, String key) {
        String v = config.apply(key);
        if (v == null) return 0;
        try {
            int n = Integer.parseInt(v.trim());
            if (n >= 0) return n;
        } catch (NumberFormatException ignored) {
            // reported below
        }
        LOGGER.severe("Invalid option parsed for ALERT " + key + ": " + v);
        return -1;
    }

    /** AHDC shift [mm] in z with respect to the center of CLAS, by torus sign. */
    private static double vzShift(DataBank runBank) {
        // inbending  --> torus -1 --> 10.6 GeV run
        // outbending --> torus +1 --> 2.24 GeV run
        return (runBank.getFloat("torus", 0) > 0) ? -67 : -36;
    }

    /** Second-pass inputs of an event; the bending direction follows the solenoid scale of RUN::config, as in the Kalman filter. */
    static EventContext secondPassContext(DataEvent event, DataBank runBank, boolean simulation, double[] beam, boolean startSubtracted) {
        return EventContext.fromEvent(event, vzShift(runBank), beam[0], beam[1], wedgeTimeOrigin(event, simulation, startSubtracted),
                runBank.getFloat("solenoid", 0) > 0);
    }

    public void setB(double B) {
        this.b = B;
    }
    public double getB() {
        return b;
    }

    /**
     * ALERTEngine service c'tor. 
     */
    public ALERTEngine() {
        super("ALERT", "whit,ouillon,pilleux", "0.1");
    }

    @Override
    public void detectorChanged(int run) {
        DatabaseConstantProvider cp = new DatabaseConstantProvider(run, "default");
        cp.loadTable("/geometry/alert/ahdc/layer_alignment");
        cp.loadTable("/geometry/alert/ahdc/wire_alignment");
        ATOF = (new AlertTOFFactory()).createDetectorCLAS(cp);
        AHDC = (new AlertDCFactory()).createDetectorCLAS(cp);
    }

    /** 
     * ALERTEngine initialization.
     * Creates the RecoBankWriter and checks for various yaml flags.
     * TODO: document flags
     */
    @Override
    public boolean init() {
        tier1 = AlertTier1.configure(this.getEngineConfigString(AlertTier1.YAML_KEY));

        if (!readKfConfig(this::getEngineConfigString) || !readGfitConfig()) {
            setFatal(); // the framework ignores the return value of init()
            return false;
        }

        rbc = new RecoBankWriter();

        modelPrePID = new ModelPrePID();
        modelPostPID = new ModelPostPID();

        Map<String, Integer> tableMap = new HashMap<>();
        tableMap.put("/calibration/alert/ahdc/gains", 3);
        if (gfitOn) {
            gfit = new GFitEngineAdapter(gfitRecovery, AlertTier1.on() ? GFitConfig.Regime.AUTO : GFitConfig.Regime.HIGH, gfitMinHits, gfitWallUm);
            tableMap.putAll(gfit.officialTables());
        }
        TrackFindingMode mode = TrackFindingMode.AI_GNN;
        String modeConfig = this.getEngineConfigString("Mode");
        if (modeConfig != null) mode = TrackFindingMode.valueOf(modeConfig);
        if (secondPassOn && mode != TrackFindingMode.AI_GNN) {
            LOGGER.warning("ALERT secondPass has no effect with Mode " + mode + ", only with AI_GNN");
            secondPassOn = false;
        }
        if (AlertTier1.on() || secondPassOn) {
            tableMap.put(BEAM_TABLE, 3);
        }
        if (beamOffsetOn && !gfitOn && !AlertTier1.on() && !secondPassOn) {
            LOGGER.warning("ALERT useBeamOffsetTable has no effect without hcTier1, gfit or secondPass");
            beamOffsetOn = false;
        }
        requireConstants(tableMap);
        this.getConstantsManager().setVariation("default");

        switch (mode) {
            case AI_MLP:            trackFinder = new AITrackFinder();       break;
            case CV_Distance:       trackFinder = new DistanceTrackFinder(); break;
            case CV_Hough:          trackFinder = new HoughTrackFinder();    break;
            case AI_GNN:            trackFinder = secondPassOn ? new Pass2TrackFinder() : new GNNTrackFinder(); break;
        }
        // PrePID/PostPID run after track finding for every mode; only matching is AI-mode specific.
        if (!AlertTier1.on() || mode == TrackFindingMode.AI_MLP || mode == TrackFindingMode.AI_GNN) {
            modelTrackMatching = new ModelTrackMatching();
        }

        this.registerOutputBank(
                "AHDC::preclusters", "AHDC::clusters", "AHDC::track",
                "AHDC::interclusters", "AHDC::docaclusters", "AHDC::ai:prediction",
                "AHDC::mc", "AHDC::kftrack", "AHDC::kffit", "AHDC::kfhits",
                "ALERT::projections", "ALERT::ai:projections", 
                "ALERT::ai:prepid", "ALERT::ai:pid");
        if (trackFinder instanceof Pass2TrackFinder) this.registerOutputBank("AHDC::trackq");

        return true;
    }

    /**
     * Process Event.
     * Main method called to process event data.
     *
     * <ul>
     * <li> Check for AHDC and ATOF banks </li>
     * <li> Project track to ATOF</li>
     * </ul>
     */
    @Override
    public boolean processDataEventUser(DataEvent event) {

        if (getFatal() || !AlertTier1.agrees(this, tier1)) return false; // recon-util does not check getFatal()

        if (!event.hasBank("AHDC::adc"))
            return false;

        if (!event.hasBank("RUN::config")) {
            return true;
        }

        DataBank runBank = event.getBank("RUN::config");

        int newRun = runBank.getInt("run", 0);
        if (newRun == 0) {
            return true;
        }


        // ===========================================================================
        // AHDC track-finding pipeline (preclustering, track finder, DOCA, helix fit)
        // Originally lived in AHDCEngine; runs here so AHDCEngine is hits-only.
        // Reads AHDC::hits produced by AHDCEngine, mutates Hit.trackId during finding,
        // then rewrites AHDC::hits and writes the cluster/track/intercluster banks.
        // ===========================================================================
        boolean simulation = event.hasBank("MC::Particle");
        final RunConstants constants = runConstants(newRun, simulation);
        if (getFatal()) return false; // a table of the run could not be read
        final double beamX = constants.beam[0];
        final double beamY = constants.beam[1];

        if (event.hasBank("AHDC::hits")) {

            // I) Reconstruct Hit list from AHDC::hits bank
            DataBank ahdcHitBank = event.getBank("AHDC::hits");
            ArrayList<Hit> AHDC_Hits = new ArrayList<>();
            for (int row = 0; row < ahdcHitBank.rows(); row++) {
                int id = ahdcHitBank.getShort("id", row);
                int superlayer = ahdcHitBank.getByte("superlayer", row);
                int layer = ahdcHitBank.getByte("layer", row);
                int wire = ahdcHitBank.getInt("wire", row);
                int adc = ahdcHitBank.getInt("adc", row);
                double doca = ahdcHitBank.getDouble("doca", row);
                double time = ahdcHitBank.getDouble("time", row);
                double tot = ahdcHitBank.getDouble("timeOverThreshold", row);
                Hit hit = new Hit(id, superlayer, layer, wire, doca, adc, time);
                hit.setWirePosition(AHDC);
                hit.setADC(adc);
                hit.setToT(tot);
                AHDC_Hits.add(hit);
            }

            // II) Track Finding via the strategy selected in init() (ALERT.Mode YAML key).
            // The implementation owns its own preclustering, cluster building, and any
            // mode-specific safety fallbacks (e.g. AITrackFinder delegates to Distance
            // when the hit count exceeds its MAX_HITS_FOR_AI threshold). The ATOF hits
            // are passed for finders that build joint AHDC+ATOF graphs (GNN); the
            // AHDC-only finders ignore them.
            List<AtofHitStub> atofHitsForGNN = extractAtofHits(event);
            TrackFinderResult trackResult;
            if (trackFinder instanceof Pass2TrackFinder secondPass) {
                EventContext ctx = secondPassContext(event, runBank, simulation, constants.secondPassBeam, ATOFEngine.isStartTimeSubtracted());
                trackResult = secondPass.findTracks(AHDC_Hits, atofHitsForGNN, ctx);
            } else {
                trackResult = trackFinder.findTracks(AHDC_Hits, atofHitsForGNN);
            }
            if (!trackResult.isValid()) {
                return false;
            }
            ArrayList<TrackCandidate> AHDC_Candidates = new ArrayList<>(trackResult.getTracks());

            // Preclusters are also written to AHDC::preclusters as a diagnostic bank;
            // PreClusterFinder is idempotent on Hit.use, so re-running it here is safe.
            PreClusterFinder preclusterfinder = new PreClusterFinder();
            preclusterfinder.findPreclusters(AHDC_Hits);
            ArrayList<PreCluster> AHDC_PreClusters = preclusterfinder.get_AHDCPreClusters();

            // IV) Global fit: DOCA refinement + helix fit.
            // Each surviving TrackCandidate is fitted into a Track; the fit is
            // dispatched on the candidate's CandidateType (see the switch below).
            int trackid = 0;
            ArrayList<DocaCluster> all_docaClusters = new ArrayList<>();
            AHDC_Candidates.removeIf(cand -> cand.get_Clusters().size() < 3);
            ArrayList<Track> AHDC_Tracks = new ArrayList<>();
            for (TrackCandidate cand : AHDC_Candidates) {
                trackid++;
                cand.set_trackId(trackid);
                // Every surviving candidate yields an AHDC::track row, even if the
                // helix fit below is skipped (its Track keeps zero parameters).
                Track track = new Track(cand);
                AHDC_Tracks.add(track);
                List<AHDCCluster> originalClusters = cand.get_Clusters();
                ArrayList<DocaCluster> docaClusters = DocaClusterRefiner.buildRefinedClusters(originalClusters);
                all_docaClusters.addAll(docaClusters);
                if (docaClusters == null || docaClusters.size() < 3 || originalClusters == null || originalClusters.size() < 3) {
                    // not enough points, skip helix fit
                    continue;
                }
                HelixFitJava h = new HelixFitJava();
                switch (cand.getType()) {
                    case AHDC_ATOF:
                        // EXTENSION HOOK: a future commit may incorporate
                        // cand.getAtofHits() as an additional fit constraint here.
                        // For now AHDC_ATOF fits exactly like AHDC_ONLY — the ATOF
                        // hits are carried on the candidate, not yet fitted.
                    case AHDC_ONLY:
                    case AHDC_VERTEX:
                    default:
                        track.setPositionAndMomentum(h.helix_fit_with_doca_selection(docaClusters, 1));
                        break;
                }
            }

            // V) Replace AHDC::hits (now with trackId) and write track-finding output banks
            DataBank recoHitsBank        = ahdcWriter.fillAHDCHitsBank(event, AHDC_Hits);
            DataBank recoPreClusterBank  = ahdcWriter.fillPreClustersBank(event, AHDC_PreClusters);
            ArrayList<AHDCCluster> AHDC_Clusters = new ArrayList<>();
            for (Track track : AHDC_Tracks) {
                AHDC_Clusters.addAll(track.get_Clusters());
            }
            DataBank recoClusterBank     = ahdcWriter.fillClustersBank(event, AHDC_Clusters);
            DataBank recoTracksBank      = ahdcWriter.fillAHDCTrackBank(event, AHDC_Tracks);
            DataBank clustersDocaBank    = ahdcWriter.fillAHDCDocaClustersBank(event, all_docaClusters);

            ArrayList<InterCluster> all_interclusters = new ArrayList<>();
            for (Track track : AHDC_Tracks) {
                all_interclusters.addAll(track.getInterclusters());
            }
            DataBank recoInterClusterBank = ahdcWriter.fillInterClusterBank(event, all_interclusters);

            event.removeBank("AHDC::hits");
            event.appendBank(recoHitsBank);
            event.appendBank(recoPreClusterBank);
            event.appendBank(recoClusterBank);
            event.appendBank(recoTracksBank);
            event.appendBank(recoInterClusterBank);
            event.appendBank(clustersDocaBank);
            if (trackFinder instanceof Pass2TrackFinder)
                event.appendBank(ahdcWriter.fillAHDCTrackQBank(event, AHDC_Tracks));

            if (simulation) {
                DataBank recoMCBank = ahdcWriter.fillAHDCMCTrackBank(event);
                event.appendBank(recoMCBank);
            }
        }
        // ===========================================================================

        // Projection, ATOF matching and the fits follow. Events without ATOF::tdc stop here, with the
        // track-finding output above, unless kfWithoutAtof is on: they then go on without ATOF hits.
        if (!kfWithoutAtof && !event.hasBank("ATOF::tdc")) return false;

        //Do we need to read the event vx,vy,vz?
        //If not, this part can be moved in the initialization of the engine.
        double eventVx=0,eventVy=0,eventVz=0; //They should be in CM
        //Track Projector Initialisation with b field
        this.b = field(eventVx, eventVy, eventVz);

        TrackProjector projector = new TrackProjector();
        projector.setB(this.b);
        projector.projectTracks(event);
        rbc.appendMatchBanks(event, projector.getProjections());

        /// ---------------------------------------------------------------------------------------
        /// Track matching using AI ---------------------------------------------------------------

        if (!event.hasBank("AHDC::track")) return false;

        DataBank bank_AHDCtracks = event.getBank("AHDC::track");
        DataBank bank_AHDCInterclusters = event.getBank("AHDC::interclusters");
        // Tier-1: ATOF::hits can be absent (the ATOF engine removes it without a valid start time)
        DataBank bank_ATOFHits = (event.hasBank("ATOF::hits") || !AlertTier1.on()) ? event.getBank("ATOF::hits") : null;

        ArrayList<Pair<Integer, Integer>> matched_ATOF_hit_id = new ArrayList<>();

        for (int i = 0; modelTrackMatching != null && bank_ATOFHits != null && i < bank_AHDCtracks.rows(); i++) {
            int track_id = bank_AHDCtracks.getInt("trackid", i);

            // Get all interclusters for this track
            ArrayList<Pair<Float, Float>> interClusters = new ArrayList<>();
            for (int j = 0; j < bank_AHDCInterclusters.rows(); j++) {
                int intercluster_track_id = bank_AHDCInterclusters.getInt("trackid", j);
                if (intercluster_track_id == track_id) {
                    float x = bank_AHDCInterclusters.getFloat("x", j);
                    float y = bank_AHDCInterclusters.getFloat("y", j);
                    interClusters.add(new Pair<>(x, y));
                }
            }
            if (interClusters.size() != 5) continue;

            float[] pred;
            try {
                pred = modelTrackMatching.prediction(interClusters);
            } catch (TranslateException ex) {
                LOGGER.warning(() -> "Exception in ALERTEngine track matching: " + ex);
                continue;
            }
            int sector_pred = (int) pred[0];
            int layer_pred = (int) pred[1];
            int wedge_pred = (int) pred[2];

            // The matching model's three argmax heads can land outside the ATOF
            // ranges (sectors 0-14, layers 0-3, wedges 0-9) when the input
            // interclusters fall outside its training distribution; the ATOFHit
            // geometry lookup chain returns null on a miss and would NPE.
            if (sector_pred < 0 || sector_pred >= 15
                    || layer_pred < 0 || layer_pred >= 4
                    || wedge_pred < 0 || wedge_pred >= 10) {
                continue;
            }

            ATOFHit hit_pred = new ATOFHit(sector_pred, layer_pred, wedge_pred, 0, 0, 0, 0f, ATOF, null, 0);
            double pred_x = hit_pred.getX();
            double pred_y = hit_pred.getY();
            double pred_z = hit_pred.getZ();

            double threshold = 20.0;
            double minDistanceSquared = threshold * threshold;

            int matchHitId = -1;

            for (int k = 0; k < bank_ATOFHits.rows(); k++) {
                int component = bank_ATOFHits.getInt("component", k);
                if (component == 10) continue;

                double hitX = bank_ATOFHits.getFloat("x", k);
                double hitY = bank_ATOFHits.getFloat("y", k);
                double hitZ = bank_ATOFHits.getFloat("z", k);

                double dx = pred_x - hitX;
                double dy = pred_y - hitY;
                double dz = pred_z - hitZ;

                double distanceSquared = dx * dx + dy * dy + dz * dz;

                if (distanceSquared < minDistanceSquared) {
                    minDistanceSquared = distanceSquared;
                    //matchAtofHit = hit;
                    matchHitId = bank_ATOFHits.getInt("id", k);
                }
            }
            matched_ATOF_hit_id.add(new Pair<>(track_id, matchHitId));
        }
        rbc.appendTrackMatchingAIBank(event, matched_ATOF_hit_id);

        HashMap<Integer, Integer> prePidByTrack = new HashMap<>();
        
        // ---------------------------------------------------------------------------------------
        // PrePID using AI. Use the ATOF model when a matched wedge and start time exist;
        // otherwise use the AHDC-only model.
        // ---------------------------------------------------------------------------------------
        if (event.hasBank("ALERT::ai:projections") && event.hasBank("AHDC::track") && event.hasBank("ATOF::hits")) {

            DataBank bankProj = event.getBank("ALERT::ai:projections");
            DataBank bankTrk  = event.getBank("AHDC::track");
            DataBank bankHit  = event.getBank("ATOF::hits");

            ArrayList<PrePIDResult> prepid_results = new ArrayList<>();
            double startTime = getEventStartTime(event);

            for (int i = 0; i < bankProj.rows(); i++) {

                int trackid = bankProj.getInt("trackid", i);
                int hitid = bankProj.getInt("matched_atof_hit_id", i);
                int trkRow = findRow(bankTrk, "trackid", trackid);
                 if (trkRow < 0) continue;

                float px = bankTrk.getFloat("px", trkRow);
                float py = bankTrk.getFloat("py", trkRow);
                float pz = bankTrk.getFloat("pz", trkRow);
                double pMag = Math.sqrt(px * px + py * py + pz * pz);
                double pt = Math.sqrt(px * px + py * py);
                float[] ahdcFeatures = {
                    bankTrk.getFloat("x", trkRow),
                    bankTrk.getFloat("y", trkRow),
                    bankTrk.getFloat("z", trkRow),
                    (float) Math.log1p(pMag),
                    (float) Math.log1p(pt),
                    (float) Math.atan2(py, px),
                    pMag > 0 ? (float) Math.acos(pz / pMag) : Float.NaN,
                    bankTrk.getInt("n_hits", trkRow),
                    (float) Math.log1p(bankTrk.getFloat("path", trkRow)),
                    (float) Math.log1p(bankTrk.getFloat("dEdx", trkRow)),
                    (float) Math.log1p(bankTrk.getFloat("chi2", trkRow))
                };
                if (!allFinite(ahdcFeatures)) continue;
                
                try {
                    float[] prediction = null;
                    int hitRow = findRow(bankHit, "id", hitid);
                    int clusterid = hitRow >= 0 ? bankHit.getInt("clusterid", hitRow) : -1;
                    if (hitRow >= 0 && Double.isFinite(startTime)) {
                        float[] atofFeatures = new float[16];
                        System.arraycopy(ahdcFeatures, 0, atofFeatures, 0, ahdcFeatures.length);
                        atofFeatures[11] = bankHit.getFloat("x", hitRow);
                        atofFeatures[12] = bankHit.getFloat("y", hitRow);
                        atofFeatures[13] = bankHit.getFloat("z", hitRow);
                        atofFeatures[14] = (float) Math.log1p(bankHit.getFloat("energy", hitRow));
                        atofFeatures[15] = (float) (bankHit.getFloat("time", hitRow) - startTime);
                        if (allFinite(atofFeatures)) {
                            prediction = modelPrePID.predictionATOF(atofFeatures);
                        }
                    }
                    if (prediction == null) {
                        prediction = modelPrePID.predictionAHDC(ahdcFeatures);
                    }
                    if (prediction != null) {
                        prepid_results.add(new PrePIDResult(trackid, clusterid, prediction));
                        prePidByTrack.put(trackid, (int) prediction[0]);
                    }
                } catch (TranslateException ex) {
                    LOGGER.warning(() -> "Exception in ALERTEngine PrePID: " + ex);
                }
            }

            rbc.appendPrePIDBank(event, prepid_results);
        }


        
        ///////////////////////////////////////////
        /// Kalmam Filter
        /// ///////////////////////////////////////
        
        /// Pre conditions
        if (!event.hasBank("AHDC::track")) {return false;}
        if (!event.hasBank("AHDC::hits")) {return false;}

        /// vz shift with respect to the center of the CLAS (mm)
        double vz_shift = vzShift(runBank);
        // atof vz shift with respect to the AHDC
        double atof_alignement = 0;

        /// Read the electron vertex
        double vz_electron = 0;
        double[] vz_error2 = {0.09, 1e10, 1e10}; // mm^2, radians^2, mm^2, error on r, phi, z
        boolean IsVertexDefined = false;
        if (event.hasBank("REC::Particle")) {
            DataBank recBank = event.getBank("REC::Particle");
            for (int row = 0; row < recBank.rows(); row++) {
                if (recBank.getInt("pid", row) == 11) {
                    vz_electron = 10*recBank.getFloat("vz",row); // conversion in mm
                    IsVertexDefined = true;

                    int status = recBank.getShort("status", row);

                    // If the electron is not from the FT, we can assign a finite resolution
                    if (Math.abs(status) / 1000 != 1) {
                        //double px = recBank.getFloat("px",row);
                        //double py = recBank.getFloat("py",row);
                        //double pz = recBank.getFloat("pz",row);
                        //double p = Math.sqrt(px*px+py*py+pz*pz);
                        //double theta = Math.acos(pz/p);
                        
                        // set the resolutions on r and z! to be done
                        vz_error2[0] = 0.09; // should depend on p and theta
                        vz_error2[2] = 64; // should depend on p and theta
                    }

                    break; // only look at the first electron
                }
            }
        }

        /// Read the list of tracks/hits from the banks AHDC::track and AHDC::hits
        DataBank trackBank = event.getBank("AHDC::track");
        DataBank hitBank = event.getBank("AHDC::hits");
        ArrayList<Track> AHDC_tracks = new ArrayList<>();
        for (int row = 0; row < trackBank.rows(); row++) {
            int trackid = trackBank.getInt("trackid", row);
            ArrayList<Hit> AHDC_hits = new ArrayList<>();
            for (int hit_row = 0; hit_row < hitBank.rows(); hit_row++) {
                if(trackid == hitBank.getInt("trackid", hit_row)) {
                    int id = hitBank.getShort("id", hit_row);
                    int superlayer = hitBank.getByte("superlayer", hit_row);
                    int layer = hitBank.getByte("layer", hit_row);
                    int wire = hitBank.getInt("wire", hit_row);
                    int adc = hitBank.getInt("adc", hit_row);
                    double doca = hitBank.getDouble("doca", hit_row);
                    double time = hitBank.getDouble("time", hit_row);
                    double tot = hitBank.getDouble("timeOverThreshold", hit_row);
                    // use raw adc in the Kalman Filter
                    double gainCorr = constants.ahdcGains.getDoubleValue("gainCorr", 1, 10*superlayer+layer, wire);
                    Hit hit = new Hit(id, superlayer, layer, wire, doca, adc/gainCorr, time);
                    hit.setWirePosition(AHDC);
                    hit.setTrackId(trackid);
                    hit.setADC(adc);
                    hit.setToT(tot);
                    AHDC_hits.add(hit);
                }
            }
            // Rebuild a hits-only TrackCandidate and wrap it in a Track seeded
            // with the banked helix-fit position/momentum (mm / MeV).
            // Invariant: AHDC_hits is non-empty. The AI_MLP path uses greedy
            // non-overlap selection so each PreCluster (and thus each Hit) belongs to at most one
            // surviving track, so the set_trackId stamping is unambiguous and every AHDC::track
            // row has matching AHDC::hits rows.
            TrackCandidate newCandidate = new TrackCandidate(AHDC_hits);
            Track newTrack = new Track(newCandidate);
            double[] vec = {
                trackBank.getFloat("x",  row),
                trackBank.getFloat("y",  row),
                trackBank.getFloat("z",  row),
                trackBank.getFloat("px", row),
                trackBank.getFloat("py", row),
                trackBank.getFloat("pz", row)
            };
            newTrack.setPositionAndMomentumVec(vec);
            newTrack.set_trackId(trackid);
            AHDC_tracks.add(newTrack);
        }

        /// Associate the electron vertex (the beamline hit) to each track
        boolean IsMC = event.hasBank("MC::Particle");
        double vz_constraint = vz_electron - (IsMC ? 0 : vz_shift); // we don't have the misalignment in simulation, to be checked again !
        for (Track track : AHDC_tracks) {
            RadialKFHit hit_beam = new RadialKFHit(beamX, beamY, vz_constraint);
            hit_beam.setCenter(beamX, beamY);
            RealMatrix measurementNoise = new Array2DRowRealMatrix(
											new double[][]{
												{vz_error2[0], 0.0000      , 0.0000},
												{0.0000      , vz_error2[1], 0.0000},
												{0.0000      , 0.0000      , vz_error2[2]}
											});//3x3;
			hit_beam.setMeasurementNoise(measurementNoise);
            track.setBeamlineHit(hit_beam);
        }

        /// Look for ATOF wedge hits predicted by the AI
        HashMap<Integer, RadialKFHit> map_ATOF_hits = new HashMap<>();
        for (Pair<Integer, Integer> pair : matched_ATOF_hit_id) {
            int trackid = pair.getKey();
            int atofid = pair.getValue();
            if (bank_ATOFHits != null && trackid > 0 && atofid > 0) {
                // recover the wedge
                for (int row = 0; row < bank_ATOFHits.rows(); row++) {
                    if (bank_ATOFHits.getShort("id", row) == atofid) {
                        double x = bank_ATOFHits.getFloat("x", row);
                        double y = bank_ATOFHits.getFloat("y", row);
                        double z = bank_ATOFHits.getFloat("z", row);
                        z += atof_alignement;
                        RadialKFHit hit = new RadialKFHit(x, y, z);
                            // error on r
                        double wedge_width = 20; //mm
                        double dr2 = Math.pow(wedge_width, 2)/12; // mm^2
                            // error on phi
                        double open_angle = Math.toRadians(6); // deg
                        double dphi2 = Math.pow(open_angle, 2)/12;
                            // error on z
                        double wedge_length = 27.7; //mm
                        double dz2 = Math.pow(wedge_length, 2)/12;
                        
                        RealMatrix measurementNoise = new Array2DRowRealMatrix(
                                                        new double[][]{
                                                            {dr2, 0.0000, 0.0000},
                                                            {0.00, dphi2, 0.0000},
                                                            {0.00, 0.0000, dz2}
                                                        });//3x3;
                        hit.setMeasurementNoise(measurementNoise);
                        map_ATOF_hits.put(trackid, hit);
                    }
                }
            }
        }

        /// Associate the ATOF hits to each track
        for (Track track : AHDC_tracks) {
            RadialKFHit hit = map_ATOF_hits.get(track.get_trackId());
            ArrayList<RadialKFHit> list = new ArrayList<>();
            if (hit != null) list.add(hit); // for now, we only consider one hit in the ATOF
            track.setATOFHits(list);
        }

        /// Intialise the Kalman Filter
        double magfieldfactor = runBank.getFloat("solenoid", 0);
        double magfield = 50*magfieldfactor;
        PDGParticle proton = PDGDatabase.getParticleById(2212);
        int Niter = 25;
        KalmanFilter KF = new KalmanFilter(proton, Niter);
        //KF.set_ATOF_detector(null);
        KF.set_ATOF_detector(ATOF); // Reference the ATOF geometry in the Kalman Filter
        KF.set_atof_alignement(atof_alignement);
        KF.set_vz_constraint(vz_constraint);
        KF.set_beam(beamX, beamY);
        // Tier-1: a Forward Tagger electron has no usable vz, so it does not restrict the z range of the seed
        KF.set_vertex_flag(IsVertexDefined && (!AlertTier1.on() || vz_error2[2] < 1e6));

        /// Do a first propagation
        KF.propagation(AHDC_tracks, magfield, IsMC);

        /// Look at the new ATOF hits predicted after projection of the track on the lower surface of the ATOF wedges
        HashMap<Integer, ArrayList<int[]>> ATOF_hits_predicted = KF.get_ATOF_hits_predicted();
        for (Track track : AHDC_tracks) {
            int trackid = track.get_trackId();
            ArrayList<int[]> possible_wedges = ATOF_hits_predicted.get(trackid);
            boolean IsHitSelected = false;
            if (bank_ATOFHits != null && possible_wedges != null) {
                for (int[] id : possible_wedges) {
                    int sector = id[0];
                    int layer  = id[1];
                    int wedge  = id[2];
                    // check if this hit exist in ATOF::hits
                    for (int row = 0; row < bank_ATOFHits.rows(); row++) {
                        if (bank_ATOFHits.getInt("sector", row) == sector && bank_ATOFHits.getInt("layer", row) == layer && bank_ATOFHits.getInt("component", row) == wedge) {
                            // create a RadialKFHit
                            double x = bank_ATOFHits.getFloat("x", row);
                            double y = bank_ATOFHits.getFloat("y", row);
                            double z = bank_ATOFHits.getFloat("z", row);
                            z += atof_alignement;
                            RadialKFHit hit = new RadialKFHit(x, y, z);
                                // error on r
                            double wedge_width = 20; //mm
                            double dr2 = Math.pow(wedge_width, 2)/12; // mm^2
                                // error on phi
                            double open_angle = Math.toRadians(6); // deg
                            double dphi2 = Math.pow(open_angle, 2)/12;
                                // error on z
                            double wedge_length = 27.7; //mm
                            double dz2 = Math.pow(wedge_length, 2)/12;
                            
                            RealMatrix measurementNoise = new Array2DRowRealMatrix(
                                                            new double[][]{
                                                                {dr2, 0.0000, 0.0000},
                                                                {0.00, dphi2, 0.0000},
                                                                {0.00, 0.0000, dz2}
                                                            });//3x3;
                            hit.setMeasurementNoise(measurementNoise);

                            ArrayList<RadialKFHit> list = new ArrayList<>();
                            list.add(hit); // for now, we only consider one hit in the ATOF
                            track.setATOFHits(list); // update the list of the ATOF hit (i.e override AI ATOF hit if it exist)

                            IsHitSelected = true;
                            break;
                        } // end id matching
                    } // end loop over atof hit
                    if (IsHitSelected) break;
                }
            }
        }

        // Tier-1: the ATOF wedge nearest in time to the predicted flight time. The flight time is the path from the vertex to the lower
        // surface of the wedge over c times the mean 1/beta (proton mass, Kalman-filter momentum at the vertex and at the wedge); among
        // the rows of the predicted wedges the hit with the smallest |t - tpred| is taken if it is inside +-WEDGE_TIME_WINDOW. Without a
        // valid start time there is no ATOF hit.
        if (AlertTier1.on() && bank_ATOFHits != null) {
            double t0 = wedgeTimeOrigin(event, IsMC, ATOFEngine.isStartTimeSubtracted());
            for (Track track : AHDC_tracks) {
                track.setATOFHits(new ArrayList<>());
                org.jlab.rec.ahdc.KalmanFilter.Stepper s2 = track.get_ATOF_S2_stepper();
                ArrayList<int[]> wedges = ATOF_hits_predicted.get(track.get_trackId());
                if (s2 == null || wedges == null || !Double.isFinite(t0)) continue;
                double p0 = Math.sqrt(track.get_px() * track.get_px() + track.get_py() * track.get_py() + track.get_pz() * track.get_pz());
                double p2 = s2.p();
                if (!(p0 > 0 && p2 > 0)) continue;
                double mp = PROTON_MASS_MEV;
                double ib = 0.5 * (Math.sqrt(1 + mp * mp / (p0 * p0)) + Math.sqrt(1 + mp * mp / (p2 * p2)));
                double tpred = t0 + s2.sTot / SPEED_OF_LIGHT_MM_NS * ib;
                int bestRow = selectWedgeRow(bank_ATOFHits, wedges, tpred, WEDGE_TIME_WINDOW);
                if (bestRow >= 0) {
                    double x = bank_ATOFHits.getFloat("x", bestRow);
                    double y = bank_ATOFHits.getFloat("y", bestRow);
                    double z = bank_ATOFHits.getFloat("z", bestRow) + atof_alignement;
                    RadialKFHit hit = new RadialKFHit(x, y, z);
                    double dphi2 = Math.pow(Math.toRadians(ATOF_WEDGE_DPHI_DEG), 2) / 12;
                    double dz2 = Math.pow(ATOF_WEDGE_DZ_MM, 2) / 12;
                    hit.setMeasurementNoise(new Array2DRowRealMatrix(new double[][]{{Math.pow(ATOF_WEDGE_DR_MM, 2) / 12, 0, 0}, {0, dphi2, 0}, {0, 0, dz2}}));
                    ArrayList<RadialKFHit> list = new ArrayList<>();
                    list.add(hit);
                    track.setATOFHits(list);
                }
            }
        }

        /// Clean AHDC bad hits
        double sigma = 0.5; // mm
        for (Track track : AHDC_tracks) {
            ArrayList<Hit> AHDC_hits = track.getHits();
            if (AlertTier1.on()) {
                // Tier-1: the residual cut is in units of the doca error of the hit and at least HITCLEAN_MIN_HITS hits stay on the track
                ArrayList<Hit> rejectedHits = new ArrayList<>();
                for (Hit hit : AHDC_hits) {
                    double hitSigma = Math.sqrt(hit.getDocaVariance());
                    if (Math.abs(hit.getResidual()) > HITCLEAN_NSIG * hitSigma) {
                        rejectedHits.add(hit);
                    }
                }
                rejectedHits.sort((a, b) -> Double.compare(Math.abs(b.getResidual()), Math.abs(a.getResidual())));
                for (Hit hit : rejectedHits) {
                    if (AHDC_hits.size() <= HITCLEAN_MIN_HITS) break;
                    AHDC_hits.remove(hit);
                }
                continue;
            }
            Iterator<Hit> it = AHDC_hits.iterator();
            while (it.hasNext()) {
                Hit hit = it.next();
                if (Math.abs(hit.getResidual()) > 3*sigma) {
                    it.remove();
                }
            }
        }

        /// Second propagation : each AHDC_tracks will be fitted
        KF.set_Niter(15);
        KF.propagation(AHDC_tracks, magfield, IsMC);

        /// Write the AHDC::kftrack bank in the event
        org.jlab.rec.ahdc.Banks.RecoBankWriter ahdc_writer = new org.jlab.rec.ahdc.Banks.RecoBankWriter();
        DataBank recoKFTracksBank   = ahdc_writer.fillAHDCKFTrackBank(event, AHDC_tracks);
        if (recoKFTracksBank != null) {
            event.appendBank(recoKFTracksBank);
        }
        if (AlertTier1.on()) event.appendBanks(ahdc_writer.fillKFFitBanks(event, AHDC_tracks));
        if (gfit != null) {
            // Global track fit of every track on its hits after the second pass, alongside the KF: AHDC::gtrack
            gfit.process(event, newRun, AHDC, this::gfitTable, AHDC_tracks, recoKFTracksBank, trackBank, vz_shift, IsMC, constants.ahdcStatus);
        }
        /// Update the AHDC::hits bank : fill the residuals
        event.removeBank("AHDC::hits");
        ArrayList<Hit> AHDC_hits = new ArrayList<>();
        for (Track track : AHDC_tracks) {
            AHDC_hits.addAll(track.getHits());
        }     
        DataBank recoKFHitsBank = ahdc_writer.fillAHDCHitsBank(event, AHDC_hits);
        event.appendBank(recoKFHitsBank); // remark: only  hits assocuated to a track are saved
        
        // Post-KF PID: score every valid ALERT::ai:projections pair independently.
        if (event.hasBank("ALERT::ai:projections") && event.hasBank("AHDC::kftrack")
                && event.hasBank("ATOF::hits") && event.hasBank("ATOF::clusters")) {
            DataBank bankProj = event.getBank("ALERT::ai:projections");
            DataBank bankKF = event.getBank("AHDC::kftrack");
            DataBank bankHit = event.getBank("ATOF::hits");
            DataBank bankCluster = event.getBank("ATOF::clusters");
            ArrayList<PIDResult> pidResults = new ArrayList<>();
            double startTime = getEventStartTime(event);

            if (Double.isFinite(startTime)) {
                for (int i = 0; i < bankProj.rows(); i++) {
                    int trackid = bankProj.getInt("trackid", i);
                    int hitid = bankProj.getInt("matched_atof_hit_id", i);
                    int trackRow = findRow(bankKF, "trackid", trackid);
                    int hitRow = findRow(bankHit, "id", hitid);
                    if (trackRow < 0 || hitRow < 0) continue;

                    int clusterid = bankHit.getInt("clusterid", hitRow);
                    int clusterRow = findRow(bankCluster, "id", clusterid);
                    if (clusterid < 0 || clusterRow < 0) continue;

                    float px = bankKF.getFloat("px", trackRow);
                    float py = bankKF.getFloat("py", trackRow);
                    float pz = bankKF.getFloat("pz", trackRow);
                    double pMag = Math.sqrt(px * px + py * py + pz * pz);
                    double pt = Math.sqrt(px * px + py * py);
                    float[] features = {
                        bankKF.getFloat("x", trackRow),
                        bankKF.getFloat("y", trackRow),
                        bankKF.getFloat("z", trackRow),
                        (float) Math.log1p(pMag),
                        (float) Math.log1p(pt),
                        (float) Math.atan2(py, px),
                        pMag > 0 ? (float) Math.acos(pz / pMag) : Float.NaN,
                        bankKF.getInt("n_hits", trackRow),
                        bankCluster.getInt("n_bar", clusterRow),
                        bankCluster.getInt("n_wedge", clusterRow),
                        (float) Math.log1p(bankKF.getFloat("dEdx", trackRow)),
                        bankKF.getFloat("sum_residuals", trackRow),
                        (float) Math.log1p(bankCluster.getFloat("energy", clusterRow)),
                        bankCluster.getFloat("x", clusterRow),
                        bankCluster.getFloat("y", clusterRow),
                        bankCluster.getFloat("z", clusterRow),
                        (float) (bankCluster.getFloat("time", clusterRow) - startTime),
                        bankCluster.getFloat("pathlength", clusterRow)
                    };
                    if (!allFinite(features)) continue;

                    try {
                        float[] prediction = modelPostPID.prediction(features);
                        if (prediction != null) {
                            pidResults.add(new PIDResult(trackid, clusterid, prediction));
                        }
                    } catch (TranslateException ex) {
                        LOGGER.warning(() -> "Exception in ALERTEngine PostPID: " + ex);
                    }
                }
            }
                if (pidResults != null && !pidResults.isEmpty()) {
                    rbc.appendPIDBank(event, pidResults);
            }     
        }
        return true;
    }

    /** magnitude of the field [T] at a point (cm); replaced in tests, which have no field maps. */
    double field(double x, double y, double z) {
        Swim swim = new Swim();
        float magField[] = new float[3];
        swim.BfieldLab(x, y, z, magField);
        return Math.sqrt(Math.pow(magField[0],2) + Math.pow(magField[1],2) + Math.pow(magField[2],2));
    }

    private static int findRow(DataBank bank, String field, int value) {
        for (int row = 0; row < bank.rows(); row++) {
            if (bank.getInt(field, row) == value) return row;
        }
        return -1;
    }

    private static boolean allFinite(float[] values) {
        for (float value : values) {
            if (!Float.isFinite(value)) return false;
        }
        return true;
    }

    /**
     * Time zero [ns] of the predicted flight time of the wedge selection, in the time scale of ATOF::hits: 0 when the ATOF engine
     * has subtracted REC::Event.startTime from the hit times ({@code startSubtracted}), else the start time itself; NaN when
     * REC::Event holds no valid start time. Without REC::Event, simulation takes the vertex time of the first MC particle.
     */
    public static double wedgeTimeOrigin(DataEvent event, boolean isMc, boolean startSubtracted) {
        if (event.hasBank("REC::Event") && event.getBank("REC::Event").rows() > 0) {
            double st = event.getBank("REC::Event").getFloat("startTime", 0);
            if (!Double.isFinite(st) || st <= 0.0) return Double.NaN;
            return startSubtracted ? 0.0 : st;
        }
        if (isMc && event.hasBank("MC::Particle") && event.getBank("MC::Particle").rows() > 0) {
            double vt = event.getBank("MC::Particle").getFloat("vt", 0);
            return Double.isFinite(vt) ? vt : Double.NaN;
        }
        return Double.NaN;
    }

    /**
     * Row of ATOF::hits among the predicted wedges {sector, layer, component} whose time is closest to
     * {@code tpred} within {@code twinT} [ns], or -1.
     */
    public static int selectWedgeRow(DataBank bankAtofHits, java.util.List<int[]> wedges, double tpred, double twinT) {
        if (bankAtofHits == null || wedges == null || !Double.isFinite(tpred) || !(twinT > 0)) return -1;
        int bestRow = -1;
        double bestDt = twinT;
        for (int[] id : wedges) {
            for (int row = 0; row < bankAtofHits.rows(); row++) {
                if (bankAtofHits.getInt("sector", row) == id[0] && bankAtofHits.getInt("layer", row) == id[1] && bankAtofHits.getInt("component", row) == id[2]) {
                    double t = bankAtofHits.getFloat("time", row);
                    if (Double.isFinite(t) && Math.abs(t - tpred) < bestDt) {
                        bestDt = Math.abs(t - tpred);
                        bestRow = row;
                    }
                }
            }
        }
        return bestRow;
    }

    private static double getEventStartTime(DataEvent event) {
        if (event.hasBank("MC::Particle")) {
            DataBank bank = event.getBank("MC::Particle");
            if (bank.rows() > 0) return bank.getFloat("vt", 0);
        }
        if (event.hasBank("REC::Event")) {
            DataBank bank = event.getBank("REC::Event");
            if (bank.rows() > 0) {
                double startTime = bank.getFloat("startTime", 0);
                if (startTime > 0) {
                    return 0.0; // REC::Event startTime is already accounted for in ATOF timing; return 0.0 to avoid double-counting.
                } else {
                    return Double.NaN;
                }
            }
        }
        return Double.NaN;
    }

    /** Extract a deduplicated list of ATOF hits from {@code ATOF::hits} for the
     *  GNN graph builder. Dedup key is {@code (sector, layer, component)} —
     *  inference-time variant of the Python dedup which also keys on track id
     *  (only needed at training time). Returns an empty list when the bank is
     *  absent. */
    private static List<AtofHitStub> extractAtofHits(DataEvent event) {
        if (!event.hasBank("ATOF::hits")) return Collections.emptyList();
        DataBank bank = event.getBank("ATOF::hits");
        int rows = bank.rows();
        Set<Long> seen = new HashSet<>();
        ArrayList<AtofHitStub> hits = new ArrayList<>(rows);
        for (int r = 0; r < rows; r++) {
            int sector    = bank.getInt("sector", r);
            int layer     = bank.getInt("layer", r);
            int component = bank.getInt("component", r);
            long key = (((long) sector * 1000L) + layer) * 1000L + component;
            if (!seen.add(key)) continue;
            double x = bank.getFloat("x", r);
            double y = bank.getFloat("y", r);
            hits.add(new AtofHitStub(sector, layer, component, x, y));
        }
        return hits;
    }

    /**
     * ALERTEngine main.
     * TODO: needs good test.
     */
    public static void main(String[] args) {

        double starttime = System.nanoTime();

        int    nEvent     = 0;
        int    maxEvent   = 1000;
        //int    myEvent    = 3;
        String inputFile  = "alert_out_update.hipo";
        String outputFile = "output.hipo";

        if (new File(outputFile).delete()) System.out.println("output.hipo is delete.");

        System.err.println(" \n[PROCESSING FILE] : " + inputFile);

        ALERTEngine en = new ALERTEngine();

        HipoDataSource reader = new HipoDataSource();
        HipoDataSync   writer = new HipoDataSync();

        en.init();

        reader.open(inputFile);
        writer.open(outputFile);

        while (reader.hasEvent() && nEvent < maxEvent) {
            nEvent++;
            // if (nEvent % 100 == 0) System.out.println("nEvent = " + nEvent);
            DataEvent event = reader.getNextEvent();

            // if (nEvent != myEvent) continue;
            // System.out.println("***********  NEXT EVENT ************");
            // event.show();

            en.processDataEvent(event);
            writer.writeEvent(event);

        }
        writer.close();

        System.out.println("finished " + (System.nanoTime() - starttime) * Math.pow(10, -9));
    }
}
