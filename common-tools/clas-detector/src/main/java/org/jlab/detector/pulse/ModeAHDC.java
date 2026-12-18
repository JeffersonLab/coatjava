package org.jlab.detector.pulse;

import java.util.List;
import java.util.ArrayList;
import org.jlab.io.base.DataBank;
import org.jlab.io.base.DataEvent;
import org.jlab.jnp.hipo4.data.Bank;
import org.jlab.utils.groups.IndexedTable;
import org.jlab.utils.groups.NamedEntry;

/**
 * A new extraction method dedicated to the AHDC signal waveform
 *
 * Some blocks of code are inspired by MVTFitter.java and Bonus12 (`createBonusBank()`)
 *
 * To do list:
 * - read pedestal from the DB when a baseline cannot be computed
 * - change the definition of ADC to be the max of the peak?
 * - fit waveforms to define arrival time (and charge)
 *
 * @author ftouchte, pilleux
 */
public class ModeAHDC extends HipoExtractor  {
    
    //Parameters, to be read from DB?
    
    //Saturation threshold should be 4095 (2^12-1)
    //But in practice waveforms saturate below it
    private final short ADC_LIMIT = 3600;
    //number of consecutive samples exceeding threshold to consider a saturation plateau
    private final int consecutiveSaturatingSamples = 3;
    //Sampling time in ns
    private final float samplingTime = 48.0f;
    //CF threshold
    private final float amplitudeFractionCFA = 0.5f;
    //For the CFD algo
    private final int binDelayCFD = 5;
    private final float fractionCFD = 0.5f;
    // dream clock for fine timestamp correction
    private final float dream_clock = 8.0f;
    
    //Waveform types:
    //wfType 6 ⇒ too small (nsamples <= 10)
    //wfType 5 ⇒ missing leading edge
    //wfType 4 ⇒ bad ToT (ToT < 300)
    //wfType 3 ⇒ pileUp // TO BE DONE
    //wfType 2 ⇒ bad trailingEdgeTime
    //wfType 1 ⇒ saturing
    //wfType 0 ⇒ OK
    // warnings: The ToT does not make sense for type 1 and 2
    //           We shoudl not apply a ToT cut on them
    
    private static class AHDCPulse extends Pulse {
        private long time_ZS;
        private int binMax;
        private int binMin;
        private int numberOfBins;
        private int effectiveNumberOfBins;
        private short[] samples;
        private float[] samplesCorr; // samples after baseline subtraction
        private float slopeMax;
        private int slopeMaxBin;
        private float fittedPedestalBin;
    }
    
    /**
     *
     */
    public void checkTheNumberOfBins(AHDCPulse p) {
        assignValidType(0, p); // default classification
        p.numberOfBins = p.samples.length;
        // check if the signal is too short
        int countNonZeros = 0;
        boolean FirstNonZeroReached = false;
        for (int i = p.samples.length-1; i >= 0; i--) {
            if (p.samples[i] > 0) {
                countNonZeros++;
                if (!FirstNonZeroReached) {
                    FirstNonZeroReached = true;
                    p.effectiveNumberOfBins = i+1; // this value can be identified as the effective number of bins
                }
            }
        }
        if (countNonZeros <= 10) assignInvalidType(p);
    }

    /**
     * Formulas taken from fitParabolic in common-tools/clas-detector/src/main/java/org/jlab/detector/decode/MVTFitter.java
     * @param x
     * @param y
     * @return {xpeak, ypeak, A, B, C} where y = f(x) = A*x*x + B*x + C
     */
    public float[] parabolicInterpolation(float[] x, float[] y) {
        if (x.length == y.length && x.length ==3) {
            float y1 = y[0];
            float y2 = y[1];
            float y3 = y[2];
            float x1 = x[0];
            float x2 = x[1];
            float x3 = x[2];
            float denom = (x1 - x2) * (x1 - x3) * (x2 - x3);
            float A = (x3 * (y2 - y1) + x2 * (y1 - y3) + x1 * (y3 - y2)) / denom;
            float B = (x3 * x3 * (y1 - y2) + x2 * x2 * (y3 - y1) + x1 * x1 * (y2 - y3)) / denom;
            float C = (x2 * x3 * (x2 - x3) * y1 + x3 * x1 * (x3 - x1) * y2 + x1 * x2 * (x1 - x2) * y3) / denom;
            float xpeak = -B / (2 * A);
            float ypeak = C - B * B / (4 * A);
            float[] result = {xpeak, ypeak, A, B, C};
            return result;
        } else {
            return  null;
        }
    }
        
    /**
     * This method assigns a new type to the waveform
     * by checking if another more restrictive type had already
     * been assigned
     *
     * @param type an int that is the new wf type to be applied
     */
    public void assignValidType(int type, AHDCPulse p){
        // if a signal has already been classified as type 1 (saturated), do nothing
        if (p.wftype != 1) {
            //We only assign a new type if a more restrictive type was not defined before
            if(type>p.wftype) p.wftype = (short) type;
        }   
    }
    
    /**
     * This method assigns an invalid type (6) to the waveform
     */
    public void assignInvalidType(AHDCPulse p){
        p.wftype = 6;
    }
    
    /**
     * This method computes the baseline,
     * determines the signal after baseline subtraction,
     * computes the max ADC and corresponding time
     * and the integral of the waveform
     *
     * @return an int for status
     *
     */
    public int waveformADCProcessing(AHDCPulse p)
    {
        
        // Find the maximum
        p.binMax = 0;
        int smax = 0;
        for (int bin = 0; bin < p.numberOfBins; bin++) {
            if (p.samples[bin] > smax) {
                smax = p.samples[bin];
                p.binMax = bin;
            }
        }

        // Find the minimum prior the maximum
        p.binMin = p.binMax;
        int smin = smax;
        for (int bin = p.binMax-1; bin >= 0; bin--) {
            if (p.samples[bin] < smin) {
                smin = p.samples[bin];
                p.binMin = bin;
            }
        }

        /// --- Compute the pedestal using a fit of 3 points around the minimum
        p.pedestal = p.samples[p.binMin]; // default value
        p.fittedPedestalBin = p.binMin; // default value
        if (p.binMin > 0 && p.binMin < p.numberOfBins-1) {
            float[] x = {p.binMin-1, p.binMin, p.binMin+1};
            float[] y = {p.samples[p.binMin-1], p.samples[p.binMin], p.samples[p.binMin+1]};
            float[] r = parabolicInterpolation(x, y);
            p.pedestal = r[1]; 
            p.fittedPedestalBin = r[0];
        }
        
        /// --- Check if the signal saturates
        ArrayList<Integer> saturatedBins = new ArrayList<>();
        for (int bin = 0; bin < p.numberOfBins; bin++) {
            if (p.samples[bin] > ADC_LIMIT) {
                saturatedBins.add(bin);
            }
        }
        if (saturatedBins.size() > consecutiveSaturatingSamples) {
            this.assignValidType(1, p); // this is a saturated signal
        }

        /// --- Compute the maximum slope
        p.slopeMax = 0;
        p.slopeMaxBin = 0;
        for (int bin = 0; bin < p.binMax; bin++) {
            float slope = (p.samples[bin+1] - p.samples[bin])/samplingTime;
            if (slope > p.slopeMax) {
                p.slopeMax = slope;
                p.slopeMaxBin = bin;
            }
        }

        /// --- Remove the baseline
        p.samplesCorr = new float[p.samples.length];
        for (int bin = 0; bin < p.numberOfBins; bin++) {
            if (bin < p.fittedPedestalBin) {
                p.samplesCorr[bin] = 0;
            } else {
                p.samplesCorr[bin] = Math.max(p.samples[bin] - p.pedestal, 0);
            }
        }

        /// --- Compute the maximum amplitude of the reduced signal
        if (p.wftype != 1) {
            // The amplitude is obtained as a parabolic interpolation of 3 points around the peak
            p.adcMax = p.samplesCorr[p.binMax]; // default value
            if (p.binMax > 0 && p.binMax < p.effectiveNumberOfBins-1) {
                float[] x = {p.binMax-1, p.binMax, p.binMax+1};
                float[] y = {p.samplesCorr[p.binMax-1], p.samplesCorr[p.binMax], p.samplesCorr[p.binMax+1]};
                float[] r = parabolicInterpolation(x, y);
                p.adcMax = r[1]; 
                float fittedBinMax = r[0];
                p.time = fittedBinMax*this.samplingTime;
            }
        } else {
            // Special treatment for saturated signals
            p.binMax = (saturatedBins.getFirst() + saturatedBins.getLast())/2; // default value, we take the middle of the saturation plateau
            p.time = p.binMax*this.samplingTime;
            // Use empirical formula
            p.adcMax = -23.095557f + 200.129443f*p.slopeMax;
        }

        /// --- Compute integral
        p.integral = 0;
        for (int bin = 0; bin < p.numberOfBins; bin++){
            p.integral += p.samplesCorr[bin];
            
        }

        return 0;
    }
    
    /**
     * This method computes the leading edge time
     * and time over threshold
     * over a constant fraction of the peak value
     *
     * @return an int for status
     *
     */
    public int waveformCFAprocessing(AHDCPulse p){
        
        // threshold
        float threshold = this.amplitudeFractionCFA*p.adcMax;

        if (threshold < ADC_LIMIT-p.pedestal) {

            //Crossing the threshold before the peak
            int binRise = -99;
            float slopeRise = 0;
            for (int bin = 0; bin <= p.binMax-1; bin++){
                if (p.samplesCorr[bin] < threshold && p.samplesCorr[bin+1] >= threshold && p.samplesCorr[bin+1]+p.pedestal < ADC_LIMIT) {
                    binRise = bin; //Here we keep only the last time the signal crosses the threshold
                    slopeRise = p.samplesCorr[binRise+1] - p.samplesCorr[binRise];
                } 
                else if (bin > 0 && p.samplesCorr[bin] < threshold && p.samplesCorr[bin+1] >= threshold) { // we enter here if p.samplesCorr[bin+1] + pdestal >= ADC_LIMIT; in that scenario, the slope is underestimated
                    binRise = bin;
                    slopeRise = p.samplesCorr[binRise] - p.samplesCorr[binRise-1]; // we extrapolate using the previous slope
                }
            }
            //If the waveform does not cross the threshold before the peak
            //it is early or is a remnant from a previous event and we cannot define a leading time
            //we set the time at zero
            if (binRise == -99) {
                this.assignValidType(5, p);
                p.leadingEdgeTime = 0;
            } else {
                //linear interpolation
                //threshold = slope*(bin-bin0)+ADC0 ==> bin = bin0 + (threshold-ADC0)/slope
                float fittedBinRise = (slopeRise == 0) ? binRise : binRise + (threshold - p.samplesCorr[binRise])/slopeRise;
                p.leadingEdgeTime = fittedBinRise*this.samplingTime;
            }
            
            //Crossing the threshold back down after the peak
            int binFall = -99;
            for (int bin = p.binMax; bin < p.numberOfBins-1; bin++){
                if (p.samplesCorr[bin] > threshold
                    && p.samplesCorr[bin+1] <= threshold
                    && p.samplesCorr[bin]>0
                    && p.samplesCorr[bin+1]>0){
                    binFall = bin+1;
                    break; //We keep only the first time the signal crosses back the threshold
                }
            }
            //If the waveform does not cross the threshold again
            //it was late and falling edge cannot be defined
            //the time corresponds to the end of the signal
            if (binFall == -99) {
                this.assignValidType(2, p);
                p.trailingEdgeTime = (p.effectiveNumberOfBins-1)*this.samplingTime;
            } else {
                float slopeFall = 0;
                if (binFall - 1 >= 0){
                    slopeFall = p.samplesCorr[binFall] - p.samplesCorr[binFall-1];
                }
                float fittedBinFall = (slopeFall == 0) ? binFall : binFall-1 + (threshold - p.samplesCorr[binFall-1])/slopeFall;
                p.trailingEdgeTime = fittedBinFall*this.samplingTime;
            }
            
            p.timeOverThreshold = p.trailingEdgeTime - p.leadingEdgeTime;
            // if binFall == -99, the ToT does not make sense
            if (p.timeOverThreshold < 300 && binFall > 0) this.assignValidType(4, p); // tot too small
        } 
        else { // they are necessary type 1, so we use the slope_max
            if (p.wftype == 1) { // extra check
                // extraplote the leading edge of the signal using the slope: caution, p.slopeMax is in ADC/ns
                p.leadingEdgeTime = (threshold-p.samplesCorr[p.slopeMaxBin])/p.slopeMax + samplingTime*p.slopeMaxBin;
                p.timeOverThreshold = p.effectiveNumberOfBins*samplingTime - p.leadingEdgeTime; // default value, the ToT does not have the same signification as for type 0
            } else { // unexpected behavior
                p.leadingEdgeTime = 0;
                p.timeOverThreshold = 0;
            }
        }
        
        return 0;
    }
    
    /**
     * This methods extracts a time using the Constant Fraction Discriminator (CFD) algorithm
     * as described in https://commons.wikimedia.org/wiki/File:CFD_Diagram1.jpg for example
     *
     * @return an int for status
     *
     */
    public int computeTimeUsingConstantFractionDiscriminator(AHDCPulse p){
        p.constantFractionTime = 0;
        if(p.wftype>=4) return 0;
        
        //int numberOfBins = this.samples.length;
        float[] signal = new float[p.numberOfBins];
        
        // signal generation
        for (int bin = 0; bin < p.numberOfBins; bin++){
            signal[bin] = (1 - this.fractionCFD)*p.samplesCorr[bin]; // we fill it with a fraction of the original signal
            if (bin < p.numberOfBins - this.binDelayCFD)
                signal[bin] += -1*this.fractionCFD*p.samplesCorr[bin + this.binDelayCFD]; // we advance and invert a complementary fraction of the original signal and superimpose it to the previous signal
        }
        // determine the two humps
        int binHumpSup = 0;
        int binHumpInf = 0;
        for (int bin = 0; bin < p.numberOfBins; bin++){
            if (signal[bin] > signal[binHumpSup])
                binHumpSup = bin;
        }
        for (int bin = 0; bin < binHumpSup; bin++){ // this loop has been added to be sure : binHumpInf < binHumpSup
            if (signal[bin] < signal[binHumpInf])
                binHumpInf = bin;
        }
        // research for zero
        int binZero = 0;
        for (int bin = binHumpInf; bin <= binHumpSup; bin++){
            if (signal[bin] < 0)
                binZero = bin; // last pass below zero
        } // at this stage : binZero < constantFractionTime/samplingTime <= binZero + 1 // constantFractionTime is determined by assuming a linear fit between binZero and binZero + 1
        float slopeCFD = 0;
        if (binZero + 1 <= p.numberOfBins)
            slopeCFD = signal[binZero+1] - signal[binZero];
        float fittedBinZero = (slopeCFD == 0) ? binZero : binZero + (0 - signal[binZero])/slopeCFD;
        p.constantFractionTime = fittedBinZero*this.samplingTime;
        
        return 0;
    }

    private void addTimeOffset(AHDCPulse p) {
        float timeOffset = p.time_ZS*this.samplingTime;
        p.time += timeOffset;
        p.leadingEdgeTime += timeOffset;
        p.trailingEdgeTime += timeOffset;
        p.constantFractionTime += timeOffset;
    }
    
    /**
     * Apply fine timestamp correction
     *
     * adapted from decode/MVTFitter.java
     *
     * @param timestamp for fine time correction
     * @param fineTimeStampResolution correspond to the dream clock (usually equals to 8; but to be checked!)
     */
    
    private void fineTimeStampCorrection(long timestamp, float fineTimeStampResolution, AHDCPulse p) {
        long fineTimeStamp = timestamp & 0x00000007; // keep and convert last 3 bits of binary timestamp
        float fineTimeCorrection = (fineTimeStamp+0.5f) * fineTimeStampResolution;
        p.time += fineTimeCorrection;
        p.leadingEdgeTime += fineTimeCorrection;
        p.trailingEdgeTime += fineTimeCorrection;
        p.constantFractionTime += fineTimeCorrection;
    }
    
    /**
     * This method extracts relevant information from the waveform
     * and builds a pulse from it
     *
     * @param pars CCDB row
     * @param id link to row in source bank
     * @param timestamp ...
     * @param time_ZS time_ZS time bin of the first channel of the AHDC pulse (linked to zero suppression; if ZS=0, time_ZS == 0)
     * @param samples ADC samples
     */
    @Override
    public List<Pulse> extract(NamedEntry pars, int id, long timestamp, long time_ZS, short... samples){
        
        //Initialize everything each time a new wf is read
        //and new adc information is extracted.
        //This is messy but avoids feeding the same arguments to all methods
        AHDCPulse pulse = new AHDCPulse();
        pulse.id = id;
        pulse.timestamp = timestamp;
        pulse.time_ZS = time_ZS;
        pulse.samples = samples;
        pulse.binMax = -99;
        
        // Pre Process
        this.checkTheNumberOfBins(pulse);
        
        //Get the ADC information from the pulse (peak ADC and time, integral)
        this.waveformADCProcessing(pulse);
        
        //Get the time overr threshold
        this.waveformCFAprocessing(pulse);
        
        //Get the CFD time
        this.computeTimeUsingConstantFractionDiscriminator(pulse);

        // Add timeOffset
        this.addTimeOffset(pulse);
        
        // Fine timestamp correction on leadingEdgeTime
        this.fineTimeStampCorrection(timestamp, dream_clock, pulse);
        
        List<Pulse> output = new ArrayList<>();
        output.add(pulse);
        return output;
    }
    
    @Override
    public void update(int n, IndexedTable it, DataEvent event, String wfBankName, String adcBankName) {
        DataBank wf = event.getBank(wfBankName);
        if (wf.rows() > 0) {
            event.removeBank(adcBankName);
            List<Pulse> pulses = getPulses(n, it, wf);
            if (pulses != null && !pulses.isEmpty()) {
                DataBank adc = event.createBank(adcBankName, pulses.size());
                for (int i=0; i<pulses.size(); ++i) {
                    copyIndices(wf, adc, i, i);
                    adc.setInt("ADC", i, (int)pulses.get(i).adcMax);
                    adc.setFloat("time", i, pulses.get(i).time);
                    adc.setFloat("leadingEdgeTime", i, pulses.get(i).leadingEdgeTime);
                    adc.setFloat("timeOverThreshold", i, pulses.get(i).timeOverThreshold);
                    adc.setFloat("constantFractionTime", i, pulses.get(i).constantFractionTime);
                    adc.setInt("integral", i, (int)pulses.get(i).integral);
                    adc.setFloat("ped", i, pulses.get(i).pedestal);
                    adc.setShort("wfType", i, pulses.get(i).wftype);
                }
                event.appendBank(adc);
            }
        }
    }
    
    @Override
    protected void update(int n, IndexedTable it, Bank wfBank, Bank adcBank) {
        if (wfBank.getRows() > 0) {
            List<Pulse> pulses = getPulses(n, it, wfBank);
            adcBank.reset();
            adcBank.setRows(pulses!=null ? pulses.size() : 0);
            if (pulses!=null && !pulses.isEmpty()) {
                for (int i=0; i<pulses.size(); ++i) {
                    copyIndices(wfBank, adcBank, pulses.get(i).id, i);
                    adcBank.putInt("ADC", i, (int)pulses.get(i).adcMax);
                    adcBank.putFloat("time", i, pulses.get(i).time);
                    adcBank.putFloat("leadingEdgeTime", i, pulses.get(i).leadingEdgeTime);
                    adcBank.putFloat("timeOverThreshold", i, pulses.get(i).timeOverThreshold);
                    adcBank.putFloat("constantFractionTime", i, pulses.get(i).constantFractionTime);
                    adcBank.putInt("integral", i, (int)pulses.get(i).integral);
                    adcBank.putFloat("ped", i, pulses.get(i).pedestal);
                    adcBank.putShort("wfType", i, pulses.get(i).wftype);
                }
            }
        }
    }
}
