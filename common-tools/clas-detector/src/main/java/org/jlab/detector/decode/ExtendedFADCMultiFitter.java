package org.jlab.detector.decode;

import java.util.ArrayList;
import java.util.List;
import org.jlab.detector.decode.FADCData.Peak;
import org.jlab.detector.decode.FADCData.Peek;

public class ExtendedFADCMultiFitter implements IFADCFitter {
    
    static final int PED_BIN1=1;
    static final int PED_BIN2=15;

    public ExtendedFADCMultiFitter(){}
    
    @Override
    public Peak[] fit(int nsa, int nsb, int tet, int pedr, short[] pulse) {

        if (pulse.length < PED_BIN2+1) return new Peak[]{};

        int ped, pedsum=0;
        double baseline, rms=0;

        if (pedr != 0) {
            // user-defined pedestal:
            baseline = ped = pedr;
        }
        else {
            // calculate pedestal:
            for (int bin = PED_BIN1+1; bin < PED_BIN2+1; bin++) {
                pedsum += pulse[bin];
                rms  += pulse[bin] * pulse[bin];
            }
            baseline = ((double) pedsum) / (PED_BIN2 - PED_BIN1);
            ped = (int)baseline;
            rms = Math.sqrt(rms / (PED_BIN2 - PED_BIN1) - baseline * baseline);
        }
        
        List<Peak> hits = new ArrayList<>(3);
        
        for (int crossBin = PED_BIN2+1; crossBin<pulse.length; crossBin++) {

            if (pulse[crossBin] > ped+tet) {

                int holdoff = 0;
                
                // find the maximum:
                for (int maxBin = crossBin; maxBin<pulse.length; maxBin++) {
                    if (pulse[maxBin] < pulse[maxBin-1]) {
                        
                        // found maximum, now make a new hit:
                        Peak f = new Peak();
                        hits.add(f);
                        f.ped = ped;
                        f.t0 = crossBin;
                        f.pulsePeakPosition = maxBin-1;
                        f.pulsePeakValue = pulse[maxBin-1];
                        
                        // define its energy:
                        for (int eBin = Math.max(crossBin-nsb,0); eBin<pulse.length && eBin<crossBin+nsa; eBin++)
                            f.adc += pulse[eBin] - f.ped;
                        
                        final double halfMax = (f.pulsePeakValue + baseline)/2;
                        
                        // find the half-max crossing upwards:
                        for (int halfBinUp = crossBin; halfBinUp < maxBin; halfBinUp++) {
                            if (pulse[halfBinUp] <= halfMax && pulse[halfBinUp+1] > halfMax) {
                                
                                // found half-height, now define timing:
                                int a0 = pulse[halfBinUp];
                                int a1 = pulse[halfBinUp+1];
                                int tcoarse = halfBinUp;
                                int tfine   = ((int) ((halfMax - a0)/(a1-a0) * 64));
                                f.t0      = (tcoarse << 6) + tfine;
                                
                                // find the half-max crossing downwards:
                                int halfBinDown;
                                for (halfBinDown = halfBinUp; halfBinDown<pulse.length-1; halfBinDown++) {
                                    if (pulse[halfBinDown] > halfMax && pulse[halfBinDown+1] <= halfMax) {
                                        f.pulseWidth = halfBinDown - halfBinUp;
                                        break;
                                    }
                                }

                                // find the return to pedestal:
                                for (int pedBin = halfBinDown+1; pedBin<pulse.length-1; pedBin++) {
                                    if (pulse[pedBin] < ped+tet) {
                                        holdoff = pedBin - crossBin;
                                        break;
                                    }
                                }
                                
                                break;
                            }
                        }
                        
                        // move search bin forward:
                        crossBin += holdoff;
                        break;
                    }
                }

                // stop if holdoff didn't get assigned:
                if (holdoff == 0) break;
            }
        }
        
        // if there's none, add one for just the pedestal:
        if (hits.isEmpty()) {
            Peak p = new Peak();
            p.ped = ped;
            hits.add(p);
        }
        
        return hits.stream().toArray(Peak[]::new);
    }

    // New intercace:
    public Peek[] fiit(int nsa, int nsb, float tet, float ped, short[] pulse) {

        if (pulse.length < PED_BIN2+1) return new Peek[]{};

        double baseline = 0;
        
        if (ped != 0) {
            // user-defined pedestal:
            baseline = ped;
        }
        else {
            // calculate pedestal:
            for (int bin = PED_BIN1+1; bin < PED_BIN2+1; bin++)
                baseline += pulse[bin];
            baseline /= (PED_BIN2 - PED_BIN1);
            ped = (int)baseline;
        }
        
        List<Peek> hits = new ArrayList<>(3);
        
        for (int crossBin = PED_BIN2+1; crossBin<pulse.length; crossBin++) {
            
            if (pulse[crossBin] > baseline+tet) {
                
                int holdoff = 0;
                        
                // find the maximum:
                for (int maxBin = crossBin; maxBin<pulse.length; maxBin++) {

                    // found the maximum:
                    if (pulse[maxBin] < pulse[maxBin-1]) {
                        
                        // make a new hit:
                        int t0 = crossBin;
                        int tmax = maxBin-1;
                        int adcmax = pulse[maxBin-1];
                        int width = 0;
                        
                        // define its energy:
                        int adc = 0;
                        for (int eBin = Math.max(crossBin-nsb,0); eBin<pulse.length && eBin<crossBin+nsa; eBin++)
                            adc += pulse[eBin] - baseline;
                        
                        final double halfMax = (adcmax + baseline)/2;

                        // find the half-max crossing upwards:
                        for (int halfBinUp = crossBin; halfBinUp < maxBin; halfBinUp++) {

                            // found the half-max:
                            if (pulse[halfBinUp] <= halfMax && pulse[halfBinUp+1] > halfMax) {
                                
                                // define timing:
                                int a0 = pulse[halfBinUp];
                                int a1 = pulse[halfBinUp+1];
                                int tcoarse = halfBinUp;
                                int tfine = ((int) ((halfMax - a0)/(a1-a0) * 64));
                                t0 = (tcoarse << 6) + tfine;
                                
                                // find the half-max crossing downwards:
                                int halfBinDown;
                                for (halfBinDown = halfBinUp; halfBinDown<pulse.length-1; halfBinDown++) {
                                    if (pulse[halfBinDown] > halfMax && pulse[halfBinDown+1] <= halfMax) {
                                        width = halfBinDown - halfBinUp;
                                        break;
                                    }
                                }

                                // find the return to "below threshold":
                                for (int pedBin=halfBinDown+1; pedBin<pulse.length-1; pedBin++) {
                                    if (pulse[pedBin] < baseline+tet) {
                                        holdoff = pedBin - crossBin;
                                        break;
                                    }
                                }

                                break;
                            }
                        }
                      
                        // add the new hit:
                        hits.add(new Peek(t0,adc,ped,width,tmax,adcmax));

                        // move search bin forward:
                        crossBin += holdoff;

                        break;
                    }
                }

                // no holdoff assigned, stop:
                if (holdoff == 0) break;
            }
        }

        // if there's none, add one for just the pedestal:
        if (hits.isEmpty()) hits.add(new Peek(0,0,ped,0,0,0));

        return hits.stream().toArray(Peek[]::new);
    }

}
