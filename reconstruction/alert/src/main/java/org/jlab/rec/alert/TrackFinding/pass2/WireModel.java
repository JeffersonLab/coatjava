package org.jlab.rec.alert.TrackFinding.pass2;

/**
 * Wire positions seen by the second-pass engine, per hit index h of the event. {@link #base} and {@link #slope} give the
 * linear azimuth phi(z) = base + slope * z used by the grid score; {@link #at} gives the wire point used by the fits.
 */
public interface WireModel {

    /** layer index 0-7 of the AHDC layers 11, 21, 22, 31, 32, 41, 42, 51. */
    int layer(int h);

    /** radius (mm) of the wire used for the helix arc term. */
    double radius(int h);

    /** wire azimuth (rad) at z = 0 of the linear model. */
    double base(int h);

    /** d phi / d z (rad/mm) of the linear model. */
    double slope(int h);

    /** wire point at z (mm): out[0] = radius, out[1] = azimuth. */
    void at(int h, double z, double[] out);
}
