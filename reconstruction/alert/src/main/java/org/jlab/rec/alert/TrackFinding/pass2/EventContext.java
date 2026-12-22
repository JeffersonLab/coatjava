package org.jlab.rec.alert.TrackFinding.pass2;

import org.jlab.io.base.DataBank;
import org.jlab.io.base.DataEvent;

/**
 * Per-event inputs of the second pass besides the AHDC hits: the forward-detector electron vertex z (AHDC frame, mm),
 * the ATOF hits, the beam position and the bending direction. Built once per event and passed with the hits; the finder keeps no event state.
 *
 * @param eleVz electron vz in the AHDC frame (mm), NaN when there is no forward electron
 * @param atof ATOF hit rows {time after the event start time, x, y, z, energy, clusterid, component} (ns, mm, MeV), in bank order
 * @param beamX beam x (mm, AHDC frame)
 * @param beamY beam y (mm, AHDC frame)
 * @param clockwise true when positive particles turn clockwise seen from +z, i.e. with the solenoid field along +z
 */
public record EventContext(double eleVz, double[][] atof, double beamX, double beamY, boolean clockwise) {

    public static final EventContext EMPTY = new EventContext(Double.NaN, new double[0][], 0.0, 0.0, false);

    public boolean hasElectron() { return !Double.isNaN(eleVz); }

    /**
     * Reads the context: the electron is the REC::Particle pid 11 row with 2000 &le; |status| &lt; 3000 (forward detector)
     * of highest transverse momentum; its vz is shifted into the AHDC frame as the Kalman filter's vertex constraint does
     * ({@code vzShift} mm in data, none in simulation).
     *
     * @param timeOrigin event start time (ns) in the time scale of ATOF::hits: 0 when it is subtracted already, NaN when unknown (no
     *                   ATOF hit is then in time)
     */
    public static EventContext fromEvent(DataEvent event, double vzShift, double beamX, double beamY, double timeOrigin, boolean clockwise) {
        double vz = Double.NaN;
        if (event.hasBank("REC::Particle")) {
            DataBank b = event.getBank("REC::Particle");
            double best = -1;
            for (int r = 0; r < b.rows(); r++) {
                if (b.getInt("pid", r) != 11 || Math.abs(b.getShort("status", r)) / 1000 != 2) continue;
                double pt = Math.hypot(b.getFloat("px", r), b.getFloat("py", r));
                if (pt > best) { best = pt; vz = 10.0 * b.getFloat("vz", r); }
            }
            if (!Double.isNaN(vz) && !event.hasBank("MC::Particle")) vz -= vzShift;
        }
        double[][] atof = new double[0][];
        if (event.hasBank("ATOF::hits")) {
            DataBank b = event.getBank("ATOF::hits");
            atof = new double[b.rows()][];
            for (int r = 0; r < b.rows(); r++)
                atof[r] = new double[] {b.getFloat("time", r) - timeOrigin, b.getFloat("x", r), b.getFloat("y", r), b.getFloat("z", r),
                    b.getFloat("energy", r), b.getInt("clusterid", r), b.getInt("component", r)};
        }
        return new EventContext(vz, atof, beamX, beamY, clockwise);
    }

    /** The event reflected in the x-z plane (y to -y), which also reverses the bending direction. */
    EventContext mirrored() {
        double[][] a = new double[atof.length][];
        for (int i = 0; i < a.length; i++) { a[i] = atof[i].clone(); a[i][2] = -a[i][2]; }
        return new EventContext(eleVz, a, beamX, -beamY, !clockwise);
    }
}
