package org.jlab.service.alert;

import static org.junit.Assert.*;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import org.jlab.analysis.physics.TestEvent;
import org.jlab.detector.base.DetectorType;
import org.jlab.geom.base.ConstantProvider;
import org.jlab.geom.detector.alert.AHDC.AlertDCDetector;
import org.jlab.geom.detector.alert.AHDC.AlertDCFactory;
import org.jlab.io.base.DataBank;
import org.jlab.io.hipo.HipoDataEvent;
import org.jlab.rec.ahdc.GlobalFit.CellGeometry;
import org.jlab.rec.ahdc.GlobalFit.HelixModel;
import org.jlab.rec.ahdc.Hit.Hit;
import org.jlab.rec.alert.AI.GNNPrediction;
import org.jlab.rec.alert.Track.TrackCandidate;
import org.jlab.rec.alert.TrackFinding.Pass2TrackFinder;
import org.jlab.rec.alert.TrackFinding.pass2.EventContext;
import org.jlab.rec.alert.TrackFinding.pass2.GeometryWireModel;
import org.jlab.rec.alert.TrackFinding.pass2.Pass2Candidate;
import org.jlab.rec.alert.TrackFinding.pass2.Pass2Engine;
import org.junit.Test;

/** The second pass on protons in the AHDC geometry, with its inputs read from the banks: both solenoid polarities and both ATOF time scales. */
public class SecondPassContextTest {

    private static final ConstantProvider ZERO_CP = new ConstantProvider() {
        @Override public boolean hasConstant(String name) { return false; }
        @Override public int length(String name) { return 0; }
        @Override public double getDouble(String name, int row) { return 0.0; }
        @Override public int getInteger(String name, int row) { return 0; }
    };
    private static final double START = 90, R_ATOF = 77;
    private static final int TOYS = 100;
    private static final double[] AXIS = {0, 0};

    private final AlertDCDetector det = new AlertDCFactory().createDetectorCLAS(ZERO_CP);
    private final CellGeometry geo = GFitEngineAdapter.geometry(det);
    private final Pass2Engine engine = new Pass2Engine();

    private static HipoDataEvent emptyEvent() {
        String old = System.getProperty("CLAS12DIR");
        if (old == null) System.setProperty("CLAS12DIR", new File("../../etc/bankdefs/hipo4").isDirectory() ? "../../" : ".");
        HipoDataEvent ev = TestEvent.get(DetectorType.ATOF);
        if (old == null) System.clearProperty("CLAS12DIR");
        ev.removeBanks(ev.getBankList());
        return ev;
    }

    /** The nearest wire of each layer to the helix u that starts at track (x, y in mm) in the field bz. */
    private List<Hit> hits(double[] u, double bz, double[] track) {
        List<Hit> hits = new ArrayList<>();
        for (int l = 0; l < 8; l++) {
            double best = 1e9;
            int wire = 0;
            for (int g = geo.layoff[l]; g < geo.layoff[l + 1]; g++) {
                double d = Math.abs(HelixModel.hhit(u, geo.wo, geo.wu, g, -bz, track[0], track[1], new double[9], -1, false, new double[5], new double[15], new double[1]));
                if (d < best) { best = d; wire = g - geo.layoff[l] + 1; }
            }
            Hit h = new Hit(l + 1, GFitEngineAdapter.LAYERS[l] / 10, GFitEngineAdapter.LAYERS[l] % 10, wire, best, 500, 100);
            h.setWirePosition(det);
            hits.add(h);
        }
        return hits;
    }

    /**
     * Number of protons found with all eight hits and a curvature within 15 % in the field bz (T, of the field map: along +z when
     * positive); the tracks start at track (x, y in mm) and the engine gets beam; seed 'S' with an ATOF hit in the event, 'A' without.
     */
    private int found(double bz, boolean startSubtracted, char seed, double[] track, double[] beam) {
        Random random = new Random(1);
        int n = 0;
        for (int toy = 0; toy < TOYS; toy++) {
            double phi = 2 * Math.PI * random.nextDouble(), theta = 1.2 + 0.6 * random.nextDouble();
            double p = 0.2 + 0.2 * random.nextDouble(), z = -100 + 200 * random.nextDouble();
            double[] u = {0, phi, Math.log(p), z, theta};

            List<Hit> hits = hits(u, bz, track);

            HipoDataEvent ev = emptyEvent();
            DataBank run = ev.createBank("RUN::config", 1);
            run.setFloat("solenoid", 0, (float) Math.signum(bz));
            run.setFloat("torus", 0, 1);
            DataBank rec = ev.createBank("REC::Event", 1);
            rec.setFloat("startTime", 0, (float) START);
            DataBank electron = ev.createBank("REC::Particle", 1);
            electron.setInt("pid", 0, 11);
            electron.setShort("status", 0, (short) -2100);
            electron.setFloat("vz", 0, (float) ((z - 67) / 10)); // lab, torus > 0
            ev.appendBanks(run, rec, electron);
            if (seed == 'S') {
                double[] o = new double[9];
                double s = 0;
                do { s += 0.1; HelixModel.pt(u, s, -bz, track[0], track[1], o); } while (Math.hypot(o[0], o[1]) < R_ATOF);
                DataBank atof = ev.createBank("ATOF::hits", 1);
                atof.setFloat("time", 0, (float) (3 + (startSubtracted ? 0 : START)));
                atof.setFloat("x", 0, (float) o[0]);
                atof.setFloat("y", 0, (float) o[1]);
                atof.setFloat("z", 0, (float) o[2]);
                atof.setShort("clusterid", 0, (short) 1);
                atof.setInt("component", 0, 10);
                ev.appendBank(atof);
            }

            EventContext ctx = ALERTEngine.secondPassContext(ev, ev.getBank("RUN::config"), false, beam, startSubtracted);
            double[] doca = hits.stream().mapToDouble(Hit::getDoca).toArray();
            boolean[] avail = new boolean[8];
            Arrays.fill(avail, true);
            double kappa = 0.299792458e-3 * Math.abs(bz) / (p * Math.sin(theta));
            for (Pass2Candidate c : engine.runChain(new GeometryWireModel(hits), doca, avail, ctx).accepted())
                if (c.seed == seed && c.hits.length == 8 && Math.abs(c.params()[1] / kappa - 1) < 0.15) n++;
        }
        return n;
    }

    /** The two directions of the field are equivalent. A few toys fail because the hits measure only distances to the wires. */
    @Test
    public void bothPolarities() {
        for (double bz : new double[] {-5, 5}) for (char seed : new char[] {'S', 'A'}) {
            int n = found(bz, true, seed, AXIS, AXIS);
            assertTrue("field " + bz + " T, seed " + seed + ": " + n + " of " + TOYS, n > 0.7 * TOYS);
        }
    }

    /** A beam 1.6 mm off axis, more than the 1.05 mm of the data, costs few tracks when its position is given; a wrong sign or a seed search without it loses 40 % or more. */
    @Test
    public void beamPosition() {
        double[] beam = {1.2, 1.1};
        for (double bz : new double[] {-5, 5}) for (char seed : new char[] {'S', 'A'}) {
            int off = found(bz, true, seed, beam, beam), on = found(bz, true, seed, AXIS, AXIS);
            assertTrue("field " + bz + " T, seed " + seed + ": " + off + " off axis, " + on + " on axis", off >= on - 15);
        }
    }

    /** A second pass on the hits of two protons, of which the network found the first: only the second is added. */
    @Test
    public void hitsOfTheFirstPassAreReserved() {
        List<Hit> first = hits(new double[] {0, 0.3, Math.log(0.3), 0, 1.4}, -5, AXIS), second = hits(new double[] {0, 3.0, Math.log(0.3), 0, 1.4}, -5, AXIS);
        ArrayList<Hit> all = new ArrayList<>(first);
        all.addAll(second);
        EventContext ctx = new EventContext(0, new double[0][], 0, 0, false);
        class Finder extends Pass2TrackFinder {
            Finder() { super(null); }
            ArrayList<TrackCandidate> after(TrackCandidate... gnn) {
                ArrayList<TrackCandidate> tracks = new ArrayList<>(List.of(gnn));
                addTracks(tracks, all, ctx);
                return tracks;
            }
        }
        assertEquals("without a track of the first pass", 2, new Finder().after().size());
        TrackCandidate gnn = new TrackCandidate(GNNPrediction.buildSuperlayerClusters(new ArrayList<>(first)));
        ArrayList<TrackCandidate> tracks = new Finder().after(gnn);
        assertEquals(2, tracks.size());
        assertSame(gnn, tracks.get(0));
        for (Hit h : tracks.get(1).getHits()) assertTrue("hit " + h + " of the first pass used again", second.contains(h));
    }

    /** With UseStartTime "false" in the ATOF engine the hit times still contain the start time, and the ATOF seed works as well. */
    @Test
    public void atofTimesWithTheStartTime() {
        assertEquals(found(-5, true, 'S', AXIS, AXIS), found(-5, false, 'S', AXIS, AXIS));
        assertTrue(found(-5, false, 'S', AXIS, AXIS) > 0);
    }
}
