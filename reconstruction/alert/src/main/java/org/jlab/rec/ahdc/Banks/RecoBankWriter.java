package org.jlab.rec.ahdc.Banks;

import org.apache.commons.math3.linear.RealMatrix;
import org.jlab.rec.alert.AlertTier1;
import org.jlab.io.base.DataBank;
import org.jlab.io.base.DataEvent;
import org.jlab.rec.alert.AI.InterCluster;
import org.jlab.rec.alert.AI.TrackPrediction;
import org.jlab.rec.ahdc.AHDCCluster.AHDCCluster;
import org.jlab.rec.ahdc.DocaCluster.DocaCluster;
import org.jlab.rec.ahdc.Hit.Hit;
import org.jlab.rec.ahdc.KalmanFilter.Stepper;
import org.jlab.rec.ahdc.PreCluster.PreCluster;
import org.jlab.rec.alert.Track.Track;
import org.jlab.rec.alert.Track.TrackCandidate;

import java.util.ArrayList;
import java.util.List;

public class RecoBankWriter {

	public DataBank fillAHDCHitsBank(DataEvent event, ArrayList<Hit> hitList) {
		if (hitList == null || hitList.size() == 0) return null;

		DataBank bank = event.createBank("AHDC::hits", hitList.size());

		for (int i = 0; i < hitList.size(); i++) {

			bank.setShort("id", i, (short) hitList.get(i).getId());
			bank.setByte("layer", i, (byte) hitList.get(i).getLayerId());
			bank.setByte("superlayer", i, (byte) hitList.get(i).getSuperLayerId());
			bank.setInt("wire", i, hitList.get(i).getWireId());
			bank.setDouble("doca", i, hitList.get(i).getDoca());
			bank.setDouble("residual", i, hitList.get(i).getResidual());
			bank.setDouble("residual_LR", i, hitList.get(i).getResidual_LR());
			bank.setDouble("time", i, hitList.get(i).getTime());
			bank.setInt("adc", i, (int) hitList.get(i).getADC());
			bank.setDouble("timeOverThreshold", i, hitList.get(i).getToT());
			bank.setInt("trackid", i, hitList.get(i).getTrackId());
		}

		return bank;
	}

	public DataBank fillPreClustersBank(DataEvent event, ArrayList<PreCluster> preClusters) {
		if (preClusters == null || preClusters.size() == 0) return null;

		DataBank bank = event.createBank("AHDC::preclusters", preClusters.size());

		for (int i = 0; i < preClusters.size(); i++) {
			bank.setFloat("x", i, (float) preClusters.get(i).get_X());
			bank.setFloat("y", i, (float) preClusters.get(i).get_Y());
		}

		return bank;
	}

	public DataBank fillClustersBank(DataEvent event, ArrayList<AHDCCluster> clusters) {
		if (clusters == null || clusters.size() == 0) return null;

		DataBank bank = event.createBank("AHDC::clusters", clusters.size());

		for (int i = 0; i < clusters.size(); i++) {
			bank.setFloat("x", i, (float) clusters.get(i).get_X());
			bank.setFloat("y", i, (float) clusters.get(i).get_Y());
			bank.setFloat("z", i, (float) clusters.get(i).get_Z());
		}

		return bank;
	}


	public DataBank fillAHDCMCTrackBank(DataEvent event) {

		DataBank particle = event.getBank("MC::Particle");
		double   x_mc     = particle.getFloat("vx", 0);
		double   y_mc     = particle.getFloat("vy", 0);
		double   z_mc     = particle.getFloat("vz", 0);
		double   px_mc    = particle.getFloat("px", 0) * 1000;
		double   py_mc    = particle.getFloat("py", 0) * 1000;
		double   pz_mc    = particle.getFloat("pz", 0) * 1000;

		int      row  = 0;
		DataBank bank = event.createBank("AHDC::mc", row + 1);
		bank.setFloat("x", row, (float) x_mc);
		bank.setFloat("y", row, (float) y_mc);
		bank.setFloat("z", row, (float) z_mc);
		bank.setFloat("px", row, (float) px_mc);
		bank.setFloat("py", row, (float) py_mc);
		bank.setFloat("pz", row, (float) pz_mc);

		return bank;
	}

	/// Number of non-null entries (Tier-1 key): one bank row per written track, no unwritten rows.
	static int nNonNull(ArrayList<Track> tracks) {
		int n = 0;
		for (Track t : tracks) if (t != null) n++;
		return n;
	}

	public DataBank fillAHDCTrackBank(DataEvent event, ArrayList<Track> tracks) {

		DataBank bank = event.createBank("AHDC::track", AlertTier1.on() ? nNonNull(tracks) : tracks.size());

		int row = 0;

		for (Track track : tracks) {
			if (track == null) continue;
			double x  = track.get_X0();
			double y  = track.get_Y0();
			double z  = track.get_Z0();
			double px = track.get_px();
			double py = track.get_py();
			double pz = track.get_pz();

			bank.setInt("trackid", row, (int) track.get_trackId());
			bank.setFloat("x", row, (float) x);
			bank.setFloat("y", row, (float) y);
			bank.setFloat("z", row, (float) z);
			bank.setFloat("px", row, (float) px);
			bank.setFloat("py", row, (float) py);
			bank.setFloat("pz", row, (float) pz);
			bank.setInt("n_hits", row, (int) track.get_n_hits());
			bank.setInt("sum_adc", row, (int) track.get_sum_adc());
			bank.setFloat("path", row, (float) track.get_path());
			bank.setFloat("dEdx", row, (float) track.get_dEdx());
			// p_drift of the track (set by the KF); -1 marks a classical-fallback track
			bank.setFloat("p_drift", row, (track.getCandidate() != null && track.getCandidate().isFallback()) ? -1f : (float) track.get_p_drift());
			bank.setFloat("chi2", row, (float) track.get_chi2());
			bank.setFloat("sum_residuals", row, (float) track.get_sum_residuals());
			row++;
		}

		return bank;
	}

	/// AHDC::trackq (ALERT secondPass key): one row per AHDC::track row, same order, keyed by trackid
	public DataBank fillAHDCTrackQBank(DataEvent event, ArrayList<Track> tracks) {
		DataBank bank = event.createBank("AHDC::trackq", nNonNull(tracks));
		int row = 0;
		for (Track track : tracks) {
			if (track == null) continue;
			TrackCandidate c = track.getCandidate();
			int source = c != null ? c.getSource() : 0;
			java.util.Set<Integer> lay = new java.util.HashSet<>();
			if (c != null) for (Hit h : c.getHits()) lay.add(10 * h.getSuperLayerId() + h.getLayerId());
			bank.setInt("trackid", row, (int) track.get_trackId());
			bank.setByte("source", row, (byte) source);
			bank.setShort("nhits", row, (short) track.get_n_hits());
			bank.setByte("nlayers", row, (byte) lay.size());
			bank.setFloat("chi2ndf", row, (float) (c != null ? c.getChi2ndf() : -1));
			row++;
		}
		return bank;
	}

	private static List<Track> validKfTracks(List<Track> tracks) {
		List<Track> valid = new ArrayList<>(tracks.size());
		for (Track track : tracks) if (isValidKfTrack(track)) valid.add(track);
		return valid;
	}

	/**
	 * The banks AHDC::kffit and AHDC::kfhits of the tier-1 fit, none without a valid track. They are separate banks because
	 * EngineProcessor writes a bank that the input dictionary knows with the columns of the input file.
	 */
	public DataBank[] fillKFFitBanks(DataEvent event, List<Track> tracks) {
		List<Track> valid = validKfTracks(tracks);
		if (valid.isEmpty()) return new DataBank[0];
		DataBank fit = event.createBank("AHDC::kffit", valid.size());
		int nHits = 0;
		for (int i = 0; i < valid.size(); i++) {
			Track track = valid.get(i);
			fit.setInt("trackid", i, track.get_trackId());
			fit.setFloat("chi2", i, (float) track.get_fit_chi2());
			fit.setInt("ndf", i, track.get_fit_ndf());
			nHits += track.getHits().size();
		}
		if (nHits == 0) return new DataBank[] {fit};
		DataBank hits = event.createBank("AHDC::kfhits", nHits);
		int row = 0;
		for (Track track : valid) {
			for (Hit hit : track.getHits()) {
				hits.setShort("id", row, (short) hit.getId());
				hits.setInt("trackid", row, track.get_trackId());
				hits.setFloat("weight", row++, (float) hit.getDafWeight());
			}
		}
		return new DataBank[] {fit, hits};
	}

	/// Here the relavant informations of the tracks are filled in the Kalman Filter
	public DataBank fillAHDCKFTrackBank(DataEvent event, ArrayList<Track> tracks) {
		if (tracks == null || tracks.isEmpty()) return null;

		List<Track> validKfTracks = validKfTracks(tracks);
		if (validKfTracks.isEmpty()) return null;

		DataBank bank = event.createBank("AHDC::kftrack", validKfTracks.size());

		int row = 0;

		for (Track track : validKfTracks) {
			double x  = track.get_X0();
			double y  = track.get_Y0();
			double z  = track.get_Z0();
			double px = track.get_px();
			double py = track.get_py();
			double pz = track.get_pz();

			bank.setInt("trackid", row, (int) track.get_trackId());
			bank.setFloat("x", row, (float) x);
			bank.setFloat("y", row, (float) y);
			bank.setFloat("z", row, (float) z);
			bank.setFloat("px", row, (float) px);
			bank.setFloat("py", row, (float) py);
			bank.setFloat("pz", row, (float) pz);
			bank.setInt("n_hits", row, (int) track.get_n_hits());
			bank.setInt("sum_adc", row, (int) track.get_sum_adc());
			bank.setFloat("path", row, (float) track.get_path());
			bank.setFloat("dEdx", row, (float) track.get_dEdx());
			bank.setFloat("p_drift", row, (float) track.get_p_drift());
			bank.setFloat("chi2", row, (float) track.get_chi2());
			bank.setFloat("sum_residuals", row, (float) track.get_sum_residuals());

			// track projection on ATOF surface S1
			Stepper stepper_s1 = track.get_ATOF_S1_stepper();
			if (stepper_s1 != null) {
				bank.setFloat("atof_s1_x", row, (float) stepper_s1.y[0]);
				bank.setFloat("atof_s1_y", row, (float) stepper_s1.y[1]);
				bank.setFloat("atof_s1_z", row, (float) stepper_s1.y[2]);
				bank.setFloat("atof_s1_path", row, (float) stepper_s1.sTot);
				bank.setFloat("atof_s1_p", row, (float) stepper_s1.p());
			}
			
			// track projection on ATOF surface S2
			Stepper stepper_s2 = track.get_ATOF_S2_stepper();
			if (stepper_s2 != null) {
				bank.setFloat("atof_s2_x", row, (float) stepper_s2.y[0]);
				bank.setFloat("atof_s2_y", row, (float) stepper_s2.y[1]);
				bank.setFloat("atof_s2_z", row, (float) stepper_s2.y[2]);
				bank.setFloat("atof_s2_path", row, (float) stepper_s2.sTot);
				bank.setFloat("atof_s2_p", row, (float) stepper_s2.p());
			}
			
			// track projection on ATOF surface S3
			Stepper stepper_s3 = track.get_ATOF_S3_stepper();
			if (stepper_s3 != null) {
				bank.setFloat("atof_s3_x", row, (float) stepper_s3.y[0]);
				bank.setFloat("atof_s3_y", row, (float) stepper_s3.y[1]);
				bank.setFloat("atof_s3_z", row, (float) stepper_s3.y[2]);
				bank.setFloat("atof_s3_path", row, (float) stepper_s3.sTot);
				bank.setFloat("atof_s3_p", row, (float) stepper_s3.p());
			}
			
			bank.setInt("atof_region", row, track.get_ATOF_region());
			bank.setByte("atof_match", row, (byte) ((track.getATOFHits().size() > 0) ? 1 : 0));

			row++;
		}

		return bank;
	}

	public DataBank fillAIPrediction(DataEvent event, ArrayList<TrackPrediction> predictions) {

		DataBank bank = event.createBank("AHDC::ai:prediction", predictions.size());

		int row = 0;

		for (TrackPrediction track : predictions) {
			bank.setFloat("x1", row, (float) track.getSuperpreclusters().get(0).getX());
			bank.setFloat("y1", row, (float) track.getSuperpreclusters().get(0).getY());
			bank.setFloat("x2", row, (float) track.getSuperpreclusters().get(1).getX());
			bank.setFloat("y2", row, (float) track.getSuperpreclusters().get(1).getY());
			bank.setFloat("x3", row, (float) track.getSuperpreclusters().get(2).getX());
			bank.setFloat("y3", row, (float) track.getSuperpreclusters().get(2).getY());
			bank.setFloat("x4", row, (float) track.getSuperpreclusters().get(3).getX());
			bank.setFloat("y4", row, (float) track.getSuperpreclusters().get(3).getY());
			bank.setFloat("x5", row, (float) track.getSuperpreclusters().get(4).getX());
			bank.setFloat("y5", row, (float) track.getSuperpreclusters().get(4).getY());

			bank.setFloat("pred", row, track.getPrediction());
			row++;
		}

		return bank;
	}

	public DataBank fillInterClusterBank(DataEvent event, ArrayList<InterCluster> interClusters) {

		int nInterClusters = interClusters.size();
		DataBank bank = event.createBank("AHDC::interclusters", nInterClusters);

		int row = 0;

		for (InterCluster interCluster : interClusters) {
			bank.setInt("trackid", row, (int) interCluster.getTrackId());
			bank.setFloat("x", row, (float) interCluster.getX());
			bank.setFloat("y", row, (float) interCluster.getY());
			row++;
		}

		return bank;
	}

	public DataBank fillAHDCDocaClustersBank(DataEvent event, ArrayList<DocaCluster> docaclusters) {

        if (docaclusters == null || docaclusters.size() == 0) return null;

		DataBank bank = event.createBank("AHDC::docaclusters", docaclusters.size());

		for (int i = 0; i < docaclusters.size(); i++) {
			bank.setFloat("x", i, (float) docaclusters.get(i).get_X());
			bank.setFloat("y", i, (float) docaclusters.get(i).get_Y());
			bank.setFloat("z", i, (float) docaclusters.get(i).get_Z());
			bank.setFloat("weight", i, (float) docaclusters.get(i).get_Weight());
			bank.setInt("pattern", i, (int) docaclusters.get(i).get_Pattern());
			bank.setInt("idx", i, (int) docaclusters.get(i).get_ClusterIndex());			
		}

        return bank;
    }

	private static boolean isValidKfTrack(Track track) {
		if (track == null || track.is_kfFailed()) return false;
		double x = track.get_X0();
		double y = track.get_Y0();
		double z = track.get_Z0();
		if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) return false;
		double px = track.get_px();
		double py = track.get_py();
		double pz = track.get_pz();
		if (!Double.isFinite(px) || !Double.isFinite(py) || !Double.isFinite(pz)) return false;
		double p = Math.sqrt(px * px + py * py + pz * pz);
		if (!Double.isFinite(p) || p <= 1e-9) return false;
		if (!Double.isFinite(track.get_path())
				|| !Double.isFinite(track.get_dEdx())
				|| !Double.isFinite(track.get_p_drift())
				|| !Double.isFinite(track.get_sum_residuals())) {
			return false;
		}
		RealMatrix mat = track.getErrorCovarianceMatrix();
		if (mat == null || mat.getRowDimension() != 6 || mat.getColumnDimension() != 6) return false;
		for (int i = 0; i < 6; i++) {
			for (int j = 0; j < 6; j++) {
				if (!Double.isFinite(mat.getEntry(i, j))) return false;
			}
		}
		return true;
	}
}
