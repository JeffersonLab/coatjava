package org.jlab.rec.ahdc.GlobalFit;

import java.util.Arrays;

/**
 * Recovery pool from the raw AHDC::adc rows: the rows of the event in no track's hit list, turned into time
 * and distance as HitReader does (its calibrated time, distance 0 for a negative time), then cut by the
 * recovery windows (GFitConfig rec*). The raw cuts of HitReader are not applied.
 */
public final class RecoveryPool {

	private RecoveryPool() {}

	/** Calibrated drift time [ns] of a leading edge; layerIdx is 0-7 in the order of CellGeometry.layoff, wire the index within that layer. */
	public interface WireTime {
		double time(int layerIdx, int wire, double leadingEdge);
	}

	/** Time-to-distance relation [mm] for a time &ge; 0; same layer and wire convention as {@link WireTime}. */
	public interface TimeToDistance {
		double doca(int layerIdx, int wire, double time);
	}

	/**
	 * Fills the pool fields (pEv, pG, pLi, pSrc, pAdc, pWf, pTime, pDoca, pLet, pTot, pPed) of ev from its raw rows.
	 * A row is kept when inTrack[row] is false, time in [recTLo, recTHi], ToT &ge; recTotMin, ADC &ge; recAdcMin and
	 * waveform type &le; recWfMax. pEv is the row index, pG the global wire ev.eg[row], pLi the layer index, pSrc 1 (derived).
	 *
	 * @param inTrack per raw row: true when the row is in a track's hit list (or masked)
	 * @return number of rows kept
	 */
	public static int fromRawRows(GFitEvent ev, GFitConfig cfg, boolean[] inTrack, WireTime wt, TimeToDistance t2d) {
		int n = ev.rLet.length, k = 0;
		int[] ie = new int[n], ig = new int[n], il = new int[n], ia = new int[n], iw = new int[n];
		double[] tm = new double[n], dc = new double[n], le = new double[n], to = new double[n], pe = new double[n];
		for (int r = 0; r < n; r++) {
			if (inTrack[r]) continue;
			double t = wt.time(ev.rLi[r], ev.rWire[r], ev.rLet[r]);
			if (t < cfg.recTLo() || t > cfg.recTHi() || ev.rTot[r] < cfg.recTotMin() || ev.rAdc[r] < cfg.recAdcMin()
					|| ev.rWf[r] > cfg.recWfMax()) continue;
			ie[k] = r; ig[k] = ev.eg[r]; il[k] = ev.rLi[r]; ia[k] = ev.rAdc[r]; iw[k] = ev.rWf[r];
			tm[k] = t; dc[k] = t < 0 ? 0.0 : t2d.doca(ev.rLi[r], ev.rWire[r], t);
			le[k] = ev.rLet[r]; to[k] = ev.rTot[r]; pe[k] = ev.rPed[r];
			k++;
		}
		ev.pEv = Arrays.copyOf(ie, k); ev.pG = Arrays.copyOf(ig, k); ev.pLi = Arrays.copyOf(il, k);
		ev.pAdc = Arrays.copyOf(ia, k); ev.pWf = Arrays.copyOf(iw, k);
		ev.pSrc = new int[k]; Arrays.fill(ev.pSrc, 1);
		ev.pTime = Arrays.copyOf(tm, k); ev.pDoca = Arrays.copyOf(dc, k); ev.pLet = Arrays.copyOf(le, k);
		ev.pTot = Arrays.copyOf(to, k); ev.pPed = Arrays.copyOf(pe, k);
		return k;
	}
}
