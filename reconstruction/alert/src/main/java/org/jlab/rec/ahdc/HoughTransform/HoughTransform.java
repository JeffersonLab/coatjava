package org.jlab.rec.ahdc.HoughTransform;

import org.jlab.rec.alert.AlertTier1;
import org.jlab.rec.ahdc.AHDCCluster.AHDCCluster;
import Jama.Matrix;
import org.jlab.rec.alert.Track.TrackCandidate;

import java.util.ArrayList;
import java.util.List;

public class HoughTransform {

    private ArrayList<TrackCandidate> _AHDCTrackCandidates;

    public HoughTransform(){
        _AHDCTrackCandidates = new ArrayList<>();
    }

    public void find_tracks(List<AHDCCluster> AHDC_Clusters){
        int matrix_size = 300;
        boolean delete = false;
        ArrayList<Integer> delete_i_max = new ArrayList<>();
        ArrayList<Integer> delete_j_max = new ArrayList<>();

        while(true){
            Matrix B = new Matrix(matrix_size + 1, matrix_size + 1, 0);
            for (AHDCCluster cluster : AHDC_Clusters) {
                double new_u = (cluster.get_U() + 0.06) / 0.12;
                double new_v = (cluster.get_V() + 0.06) / 0.12;
                B.set((int) (new_u * matrix_size), (int) (new_v * matrix_size), 1);
            }

            ArrayList<Double> theta_ = new ArrayList<>();
            for(double number = 0.1; number <= Math.PI + 0.1; number += (Math.PI)/1500){
                theta_.add(number);
            }

            Matrix C = new Matrix(matrix_size + 1, matrix_size + 1, 0);
            for(int u = 0; u < matrix_size + 1; u++){
                for(int v = 0; v < matrix_size + 1; v++){
                    if(B.get(u,v) == 1){
                        for(double theta : theta_){
                            double rho = (((double) u) / matrix_size * 0.06 - 0.03) * Math.cos(theta) + (((double) v) / matrix_size * 0.06 - 0.03) * Math.sin(theta);
                            double new_rho = (rho + 0.06) / 0.12;
                            double new_theta = (theta - 0.1) / Math.PI;
                            C.set((int)(new_theta * matrix_size), (int)(new_rho * matrix_size), C.get((int)(new_theta * matrix_size), (int)(new_rho * matrix_size)) + 1);
                        }
                    }
                }
            }

            if(delete){
                for(int i = 0; i<delete_i_max.size(); i++){
                    for(int ii = -1; ii<2; ii++ ){
                        for(int jj = -1; jj<2; jj++){
                            int row = delete_i_max.get(i) + ii;
                            int column = delete_j_max.get(i) + jj;
                            // Edge-bin maxima previously attempted to clear row/column -1,
                            // causing CV_Hough reconstruction to abort for that event.
                            // C has matrix_size + 1 rows/columns, indexed 0 through matrix_size.
                            if (!AlertTier1.on() || row >= 0 && row <= matrix_size && column >= 0 && column <= matrix_size) {
                                C.set(row, column, 0);
                            }
                        }
                    }
                }
            }

            double max_Element = - 1;
            int i_max = - 1;
            int j_max = - 1;

            for(int i = 0; i < matrix_size + 1; i++){
                for(int j = 0; j < matrix_size + 1; j++){
                    if(C.get(i, j) > max_Element){
                        max_Element = C.get(i, j);
                        i_max = i;
                        j_max = j;

                    }
                }
            }

            if(max_Element < 6){break;}

            double theta = ((double) i_max) / matrix_size * Math.PI + 0.1;
            double rho = ((double) j_max) / matrix_size *  0.12 - 0.06;


            if(rho == 0.0){rho = 0.0000001;}

            double r = Math.abs(1/(2*rho));
            double a = Math.cos(theta)/(2*rho);
            double b = Math.sin(theta)/(2*rho);

            ArrayList<AHDCCluster> possible_cluster_of_track = new ArrayList<>();
            for(AHDCCluster cluster: AHDC_Clusters){
                double distance = Math.abs(Math.sqrt(Math.pow((cluster.get_X() - a),2)  + Math.pow((cluster.get_Y() - b),2)) - r);
                if(distance < 4){
                    possible_cluster_of_track.add(cluster);
                }
            }

            if(possible_cluster_of_track.size() > 0){
                double x_0 = possible_cluster_of_track.get(0).get_X();
                double y_0 = possible_cluster_of_track.get(0).get_Y();

                ArrayList<AHDCCluster> cluster_track = new ArrayList<>();
                ArrayList<AHDCCluster> cluster_to_remove = new ArrayList<>();

                for(AHDCCluster other_cluster: possible_cluster_of_track){
                    double distance = Math.sqrt( (other_cluster.get_X() - x_0)*(other_cluster.get_X() - x_0)
                            + (other_cluster.get_Y() - y_0)*(other_cluster.get_Y() - y_0) );
                    if(distance < 50){
                        cluster_track.add(other_cluster);
                    }
                }

                for(int i = 0; i < cluster_track.size()-1; i++){
                    if(cluster_track.get(i).get_Radius() == cluster_track.get(i+1).get_Radius()){
                        double distance_1 = Math.abs(Math.sqrt( (cluster_track.get(i).get_X() - a)*(cluster_track.get(i).get_X() - a)
                                + (cluster_track.get(i).get_Y() - b)*(cluster_track.get(i).get_Y() - b)) - r);
                        double distance_2 = Math.abs(Math.sqrt( (cluster_track.get(i+1).get_X() - a)*(cluster_track.get(i+1).get_X() - a)
                                + (cluster_track.get(i+1).get_Y() - b)*(cluster_track.get(i+1).get_Y() - b)) - r);
                        if(distance_1<distance_2){cluster_to_remove.add(cluster_track.get(i+1));}
                        else{cluster_to_remove.add(cluster_track.get(i));}
                    }
                }

                ArrayList<AHDCCluster> cluster_to_remove_without_double = new ArrayList<>();
                for(AHDCCluster cluster: cluster_to_remove){
                    if(!containsCluster(cluster_to_remove_without_double, cluster.get_Phi(), cluster.get_Radius())){
                        cluster_to_remove_without_double.add(cluster);
                    }
                }

                for(AHDCCluster cluster: cluster_to_remove_without_double){
                    cluster_track.remove(cluster);
                }

                if(cluster_track.size() > 2){
                    TrackCandidate track = new TrackCandidate(cluster_track);
                    _AHDCTrackCandidates.add(track);
                    for(AHDCCluster cluster: cluster_track){AHDC_Clusters.remove(cluster);}
                }
                else{
                    delete = true;
                    delete_i_max.add(i_max);
                    delete_j_max.add(j_max);
                }
            }
            if(possible_cluster_of_track.size() == 0){
                delete = true;
                delete_i_max.add(i_max);
                delete_j_max.add(j_max);
            }
        }
    }

    public boolean containsCluster(final List<AHDCCluster> list, double phi, double radius){
        return list.stream().anyMatch(o -> o.get_Radius() == (radius) && o.get_Phi() == phi);
    }

    public ArrayList<TrackCandidate> get_AHDCTrackCandidates() {
        return _AHDCTrackCandidates;
    }

    public void set_AHDCTrackCandidates(ArrayList<TrackCandidate> _AHDCTrackCandidates) {
        this._AHDCTrackCandidates = _AHDCTrackCandidates;
    }
}
