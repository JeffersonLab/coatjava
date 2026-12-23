package org.jlab.detector.decode;

import java.util.ArrayList;
import java.util.List;
import org.jlab.detector.decode.FADCData.Peak;
import org.jlab.detector.decode.FADCData.Peek;

public class ExtendedFADCMultiFitter2 implements IFADCFitter {
    
    static final int PED_BIN1=1;
    static final int PED_BIN2=15;

    public ExtendedFADCMultiFitter2(){}
    
    public Peak[] fit(int nsa, int nsb, int tet, int pedr, short[] pulse) {
        return null;
    }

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
        return hits.stream().toArray(Peek[]::new);
    }

}
