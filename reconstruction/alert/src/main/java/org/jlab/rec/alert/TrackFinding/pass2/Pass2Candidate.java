package org.jlab.rec.alert.TrackFinding.pass2;

/** A candidate of the second-pass engine. Hit entries are indices into the event's hit list. */
public final class Pass2Candidate {

    /** 'S' (ATOF + electron-vz seed) or 'A' (AHDC-only seed). */
    public final char seed;
    /** search parameters (phi0, kappa, vz, t) and the search fit's chi2/ndf. */
    public double[] th;
    public double chi2n;
    public int[] hits;
    public int nlay;
    /** final-fit parameters and chi2/ndf (null and NaN before a final fit). */
    public double[] thFit;
    public double chi2nFit = Double.NaN;
    /** cand | ok | nhits | noconv | kbound | chi2 | shared, null before the arbiter. */
    public String status;
    /** hits lost to an earlier accepted candidate. */
    public int shared;
    /** priors {index, value, sigma} on (phi0, kappa, vz, t). */
    final double[][] prior;

    Pass2Candidate(char seed, double[] th, double chi2n, int[] hits, int nlay, double[][] prior) {
        this.seed = seed; this.th = th; this.chi2n = chi2n; this.hits = hits; this.nlay = nlay;
        this.prior = prior;
    }

    /** final-fit parameters when a final fit ran, else the search parameters. */
    public double[] params() { return thFit != null ? thFit : th; }
}
