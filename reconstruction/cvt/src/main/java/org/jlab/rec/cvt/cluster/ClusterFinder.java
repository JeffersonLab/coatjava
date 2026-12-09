package org.jlab.rec.cvt.cluster;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.jlab.rec.cvt.Constants;
import org.jlab.rec.cvt.hit.Hit;

/**
 *
 *
 *
 */
public class ClusterFinder {

    static final int NSTRIP = 1200; // max number of strips
    static final int NLAYR = 6;
    static final int NSEC = 18;

    static class HitMapPool extends ConcurrentLinkedQueue<Hit[][][]> {
        public HitMapPool() {
            super();
            for (int i=0; i<64; i++)
                add(new Hit[NSTRIP][NLAYR][NSEC]);
        }
        @Override
        public Hit[][][] poll() {
            Hit[][][] x = super.poll();
            for (int i=0; i<NSTRIP; i++) {
                for (int j=0; j<NLAYR; j++) {
                    for (int k=0; k<NSEC; k++) {
                        x[i][j][k] = null;
                    }
                }
            }
            return x;
        }
    }

    static HitMapPool pool = new HitMapPool();

    /**
     * Status test applied to every hit before clustering.
     * Bit 2 (time window) rejects the hit only when timeCuts is on,
     * bit 4 (HV below the first threshold) only when bmtHVCuts is on,
     * and bits 0, 1 and 3 always reject it. Bits 5 and 6 do not.
     *
     * @param hit the hit
     * @return true if the hit can be used to build clusters
     */
    public static boolean passesStatusCuts(Hit hit) {
        int status = hit.getStrip().getStatus();
        if (Constants.getInstance().timeCuts && (status & 0b00100) != 0) // bit2 for time range
            return false;
        if (Constants.getInstance().bmtHVCuts && (status & 0b10000) != 0) // bit4 for inefficiency HV
            return false;
        return (status & 0b1011) == 0;
    }

    public static ArrayList<Cluster> findClusters(List<Hit> hits2) // the number of strips depends on the layer 
    {
        // a Hit Array is used to identify clusters		
        Hit[][][] HitArray = pool.poll();

        // initializing non-zero Hit Array entries
        // with valid hits
        for (Hit hit : hits2) {

            if (hit.getStrip().getStrip() == -1)
                continue;

            if (!passesStatusCuts(hit))
                continue;

            int w = hit.getStrip().getStrip();
            int l = hit.getLayer();
            int s = hit.getSector();
            
            if (w > 0 && w < NSTRIP) {
                HitArray[w - 1][l - 1][s - 1] = hit; 
            }
        }

        int cid = 1;  // cluster id, will increment with each new good cluster
        ArrayList<Cluster> clusters = new ArrayList<>();

        // for each layer and sector, a loop over the strips
        // is done to define clusters in that module's layer
        // clusters are delimited by strips with no hits 
        for (int s = 0; s < NSEC; s++) {
            for (int l = 0; l < NLAYR; l++) {
                int si = 0;  // strip index in the loop

                // looping over all strips
                while (si < NSTRIP) {
                    // if there's a hit, it's a cluster candidate
                    if (HitArray[si][l][s] != null || (si < NSTRIP - 1 && HitArray[si + 1][l][s] != null)) { 
                        
                        Cluster this_cluster = null;
                        
                        // adding all hits in this and all the subsequent
                        // strip until there's a strip with no hit
                        while ((si < NSTRIP - 1 && HitArray[si + 1][l][s] != null) || (HitArray[si][l][s] != null && si < NSTRIP)) {
                            if (HitArray[si][l][s] != null) { // continue clustering skipping over bad hit
                                if (this_cluster == null) {
                                    Hit seed = HitArray[si][l][s];
                                    this_cluster = new Cluster(seed.getDetector(), seed.getType(), seed.getSector(), l + 1, cid++);
                                    this_cluster.setId(clusters.size() + 1);
                                }
                                this_cluster.add(HitArray[si][l][s]);
                            }
                            si++;
                        }

                        if (this_cluster != null) {
                    
                            if (this_cluster.size() > 2) {
                                for(int hi = 1; hi<this_cluster.size()-1; hi++) { //interpolate between neighboring strips
                                    if(this_cluster.get(hi).getStrip().getEdep()<this_cluster.get(hi-1).getStrip().getEdep()
                                            && this_cluster.get(hi).getStrip().getEdep()<this_cluster.get(hi+1).getStrip().getEdep()) {
                                        this_cluster.get(hi).getStrip().setEdep(0.5*(this_cluster.get(hi-1).getStrip().getEdep()+this_cluster.get(hi+1).getStrip().getEdep()));
                                    }
                                }
                            }
                            for (Hit h : this_cluster) {
                                h.setAssociatedClusterID(this_cluster.getId());
                                //h.newClustering = true; //RDV fix me!
                            }
                            
                            this_cluster.calc_CentroidParams();
                            //if(this_cluster.getDetector()==DetectorType.BST) {
                            //    for (Hit h : this_cluster) {
                            //        h.newClustering = false;
                            //    }
                            //}
                            Collections.sort(this_cluster);
                            
                            //make list of clusters
                            clusters.add(this_cluster);
                        }
                    }
                    
                    // if no hits, check for next wire coordinate
                    si++;
                }
            }
        }
        pool.offer(HitArray);
        return clusters;

    }

}
