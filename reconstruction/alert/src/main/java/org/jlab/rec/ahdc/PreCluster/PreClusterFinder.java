package org.jlab.rec.ahdc.PreCluster;

import org.jlab.rec.alert.AlertTier1;
import org.jlab.rec.ahdc.Hit.Hit;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Queue;

public class PreClusterFinder {

	private ArrayList<PreCluster> _AHDCPreClusters;
	// Tier-1 precluster compatibility: maximum time difference (ns) and ADC ratio between neighbouring hits
	private static final double DT_MAX = 180.0;
	private static final double ADC_RATIO_MAX = 10.0;
	private int getNextWire(int wireId, int totalWires) { return wireId == totalWires ? 1 : wireId + 1; }
    private int getPreviousWire(int wireId, int totalWires) { return wireId == 1 ? totalWires : wireId - 1; }

	public PreClusterFinder() {
		_AHDCPreClusters = new ArrayList<>();
	}

	private static double effectiveAdc(Hit h) {
		double a = h.getADC();
		return (a > 0.0) ? a : h.getRawADC();
	}

	private boolean isCompatible(Hit currentHit, Hit cand, Hit seedHit) {
		if (Double.isFinite(currentHit.getTime()) && Double.isFinite(cand.getTime())) {
			if (Math.abs(currentHit.getTime() - cand.getTime()) > DT_MAX) {
				return false;
			}
			if (Double.isFinite(seedHit.getTime()) && Math.abs(seedHit.getTime() - cand.getTime()) > DT_MAX) {
				return false;
			}
		}
		double adcCur = effectiveAdc(currentHit);
		double adcCand = effectiveAdc(cand);
		double adcSeed = effectiveAdc(seedHit);
		if (adcCur > 0.0 && adcCand > 0.0) {
			if (Math.max(adcCur, adcCand) / Math.min(adcCur, adcCand) > ADC_RATIO_MAX) {
				return false;
			}
		}
		if (adcSeed > 0.0 && adcCand > 0.0) {
			if (Math.max(adcSeed, adcCand) / Math.min(adcSeed, adcCand) > ADC_RATIO_MAX) {
				return false;
			}
		}
		return true;
	}

	private static void removeExactHit(Map<Integer, List<Hit>> wireToHits, Hit seedHit) {
		List<Hit> wireHits = wireToHits.get(seedHit.getWireId());
		if (wireHits == null) {
			return;
		}
		for (Iterator<Hit> it = wireHits.iterator(); it.hasNext(); ) {
			if (it.next() == seedHit) {
				it.remove();
				break;
			}
		}
		if (wireHits.isEmpty()) {
			wireToHits.remove(seedHit.getWireId());
		}
	}
	
    private ArrayList<ArrayList<Hit>> fillAllLayers(List<Hit> hits) {
        // Define layer configurations: [superLayer, layer]
        int[][] layerConfig = {{1, 1}, {2, 1}, {2, 2}, {3, 1}, {3, 2}, {4, 1}, {4, 2}, {5, 1}};

        ArrayList<ArrayList<Hit>> layers = new ArrayList<>();
        for (int i = 0; i < layerConfig.length; i++) { layers.add(new ArrayList<>()); }

        for (Hit hit : hits) {
            for (int i = 0; i < layerConfig.length; i++) {
                if (layerConfig[i][0] == hit.getSuperLayerId() && layerConfig[i][1] == hit.getLayerId()) {
                    hit.setUse(false);
                    layers.get(i).add(hit);
                    break;
                }
            }
        }

        Comparator<Hit> phiComparator = AlertTier1.on()
                ? Comparator.comparingDouble(Hit::getPhi).thenComparingDouble(Hit::getTime)
                : Comparator.comparingDouble(Hit::getPhi);
        for (ArrayList<Hit> layer : layers) { layer.sort(phiComparator); }

        return layers;
    }

    private void findPreclustersStock(List<Hit> AHDC_hits) {
		AHDC_hits.sort(Comparator.comparingDouble(Hit::getRadius));
        ArrayList<ArrayList<Hit>> all_super_layer = fillAllLayers(AHDC_hits);
        ArrayList<PreCluster> preclusters = new ArrayList<>();

        for (ArrayList<Hit> layer : all_super_layer) {
            Map<Integer, Hit> wireToHit = new HashMap<>();
            for (Hit hit : layer) {
                if (hit.is_NoUsed()) wireToHit.put(hit.getWireId(), hit);
            }

            for (Hit seedHit : layer) {
                if (seedHit.is_NoUsed()) {
                    ArrayList<Hit> clusterHits = new ArrayList<>();
                    Queue<Hit> toProcess = new LinkedList<>();

                    toProcess.add(seedHit);
                    seedHit.setUse(true);
                    wireToHit.remove(seedHit.getWireId());

                    while (!toProcess.isEmpty()) {
                        Hit currentHit = toProcess.poll();
                        clusterHits.add(currentHit);

                        int totalWires = currentHit.getNbOfWires();
                        int nextWire = getNextWire(currentHit.getWireId(), totalWires);
                        int prevWire = getPreviousWire(currentHit.getWireId(), totalWires);

                        for (int adjacentWire : new int[]{nextWire, prevWire}) {
                            Hit adjacentHit = wireToHit.get(adjacentWire);
                            if (adjacentHit != null) {
                                adjacentHit.setUse(true);
                                wireToHit.remove(adjacentWire);
                                toProcess.add(adjacentHit);
                            }
                        }
                    }

                    preclusters.add(new PreCluster(clusterHits));
                }
            }
        }
        _AHDCPreClusters = preclusters;
    }

    public void findPreclusters(List<Hit> AHDC_hits) {
        if (!AlertTier1.on()) {
            findPreclustersStock(AHDC_hits);
            return;
        }
        if (AHDC_hits == null || AHDC_hits.isEmpty()) {
            _AHDCPreClusters = new ArrayList<>();
            return;
        }
		AHDC_hits.sort(Comparator.comparingDouble(Hit::getRadius));
        ArrayList<ArrayList<Hit>> all_super_layer = fillAllLayers(AHDC_hits);
        ArrayList<PreCluster> preclusters = new ArrayList<>();

        for (ArrayList<Hit> layer : all_super_layer) {
            Map<Integer, List<Hit>> wireToHits = new HashMap<>();
            for (Hit hit : layer) {
                if (hit.is_NoUsed()) {
                    wireToHits.computeIfAbsent(hit.getWireId(), k -> new ArrayList<>()).add(hit);
                }
            }

            for (Hit seedHit : layer) {
                if (seedHit.is_NoUsed()) {
                    ArrayList<Hit> clusterHits = new ArrayList<>();
                    Queue<Hit> toProcess = new LinkedList<>();

                    toProcess.add(seedHit);
                    seedHit.setUse(true);
                    removeExactHit(wireToHits, seedHit);

                    while (!toProcess.isEmpty()) {
                        Hit currentHit = toProcess.poll();
                        clusterHits.add(currentHit);

                        int sameWire = currentHit.getWireId();
                        int totalWires = currentHit.getNbOfWires();
                        List<Integer> targetWires = new ArrayList<>(3);
                        targetWires.add(sameWire);
                        if (totalWires > 1) {
                            int nextWire = getNextWire(sameWire, totalWires);
                            int prevWire = getPreviousWire(sameWire, totalWires);
                            if (nextWire != sameWire) {
                                targetWires.add(nextWire);
                            }
                            if (prevWire != sameWire && prevWire != nextWire) {
                                targetWires.add(prevWire);
                            }
                        }

                        for (int targetWire : targetWires) {
                            List<Hit> candidates = wireToHits.get(targetWire);
                            if (candidates == null) {
                                continue;
                            }
                            for (Iterator<Hit> it = candidates.iterator(); it.hasNext(); ) {
                                Hit cand = it.next();
                                if (cand.is_NoUsed() && isCompatible(currentHit, cand, seedHit)) {
                                    cand.setUse(true);
                                    it.remove();
                                    toProcess.add(cand);
                                }
                            }
                            if (candidates.isEmpty()) {
                                wireToHits.remove(targetWire);
                            }
                        }
                    }

                    preclusters.add(new PreCluster(clusterHits));
                }
            }
        }
        _AHDCPreClusters = preclusters;
    }	


	public ArrayList<PreCluster> get_AHDCPreClusters() {
		return _AHDCPreClusters;
	}

	public void set_AHDCPreClusters(ArrayList<PreCluster> _AHDCPreClusters) {
		this._AHDCPreClusters = _AHDCPreClusters;
	}
}
