package org.jlab.rec.ahdc.GlobalFit;

/**
 * Inputs of one track fit as primitive arrays: the track hits (hg/hm/hism/hsig/hh/hcls/hrow) and the seed of one row of the
 * track table. Immutable by convention; the arrays are not copied.
 */
public final class GFitTrack {
	public final int trackid;
	/** global wire index, doca [mm], sigma [mm], half pitch [mm], smear class (0 ok, 1 early, 2 very early), layer class, row in event. */
	public final int[] hg;
	public final double[] hm, hsig, hh;
	public final int[] hism, hcls, hrow;
	/** seed of the track: phi [rad], p [GeV], theta [rad], z [mm]. */
	public final double seedPhi, seedP, seedTheta, seedZ;
	/** optional per-hit waveform type and baseline-subtracted pedestal delta (null when unavailable), read by the outlier pruning and the quality gate. */
	public int[] hwft;
	public double[] hdped;

	public GFitTrack(int trackid, int[] hg, double[] hm, double[] hsig, double[] hh, int[] hism, int[] hcls, int[] hrow,
			double seedPhi, double seedP, double seedTheta, double seedZ) {
		this.trackid = trackid;
		this.hg = hg; this.hm = hm; this.hsig = hsig; this.hh = hh; this.hism = hism; this.hcls = hcls; this.hrow = hrow;
		this.seedPhi = seedPhi; this.seedP = seedP; this.seedTheta = seedTheta; this.seedZ = seedZ;
	}

	public int nHits() { return hg.length; }
}
