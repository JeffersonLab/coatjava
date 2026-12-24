package org.jlab.rec.alert.TrackFinding.pass2;

/**
 * Constants of the second-pass AHDC track finder, one set for p, d, 3He and 4He. Lengths in mm, angles in rad,
 * curvature kappa in 1/mm, times in ns. The values go together: changing one needs a new validation of the finder.
 */
public final class Pass2Config {

    /** Layer radii (mm) of the 8 AHDC layers 11, 21, 22, 31, 32, 41, 42, 51, used by the grid score. */
    public static final double[] RAD_L = {32., 38., 42., 48., 52., 58., 62., 68.};

    public final double[] kgrid = arange(0.0015, 0.0125 + 1e-12, 0.001);
    public final double[] tgrid = {-0.5, -0.25, 0.0, 0.25, 0.5, 0.75, 1.0};
    public final double tPrior = 0.25, tPriorSig = 1.0, kapMin = 0.0006, kapMax = 0.014, dphi0 = 0.03, tolGrid = 2.0, tolFit = 1.0,
            sigH = 0.5, roadDeg = 20.0, sigzA = 30.0, sigvz = 14.0, sigvzNoEle = 100.0, sigA = 5.0, chi2nMax = 6.0,
            atofT0 = -2.0, atofT1 = 12.0, ffSigma = 0.5, ffChi2nMax = 3.0, convDphi = 1e-5;
    public final int maxper = 2, minhits = 5, minlay = 4, minlayA = 5, nrepS = 2, nrepA = 3, ffMinhits = 5, ffMinlay = 4, ffMaxit = 12;
    /** phi0 grids of the AHDC-only search (full azimuth) and of the ATOF road (about the ATOF azimuth). */
    public final double[] ph0A = arange(-Math.PI, Math.PI, dphi0);
    public final double[] ph0S = arange(-roadDeg * (Math.PI / 180.0), roadDeg * (Math.PI / 180.0) + 1e-9, dphi0);

    /** Evenly spaced values in [start, stop): value i is start + i * ((start + step) - start). */
    static double[] arange(double start, double stop, double step) {
        int n = (int) Math.ceil((stop - start) / step);
        if (n <= 0) return new double[0];
        double[] v = new double[n];
        v[0] = start;
        if (n > 1) v[1] = start + step;
        double delta = (n > 1 ? v[1] : start + step) - start;
        for (int i = 2; i < n; i++) v[i] = start + i * delta;
        return v;
    }
}
