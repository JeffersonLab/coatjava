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
 * An opt-in high-occupancy mode (constructor argument) adds, on top of the algorithm above:
 * a tail-aware baseline for pulses riding on the decaying tail of an earlier hit, first threshold
 * crossing on the rising edge, a falling-edge clip fix, a ToT cut of 225 ns, and pile-up waveform
 * type 3 with bounded sub-window extraction (one pulse kept per waveform).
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

    //High-occupancy mode, see the class description
    private final boolean highRate;

    //Number of samples defining the high-occupancy tail-baseline trigger
    private final int nBaselineSamples = 4;
    //Tail baseline model (high-occupancy mode): decay constant of the tail in samples, quiet pedestal (ADC), ridge weight of the pedestal prior.
    //These values, and the pedestal and pile-up thresholds below, were fitted on RG-L AHDC waveforms (2.24 GeV data).
    private static final double TAIL_TAU = 5.75;
    private static final double PED_QUIET = 260.1;
    private static final double TAIL_LAM = 2.0;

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
    //wfType 4 ⇒ bad ToT (ToT < 300; 225 in high-occupancy mode)
    //wfType 3 ⇒ pileUp (high-occupancy mode only: bounded sub-window extraction)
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
        private double tailAmp = 0.0; // amplitude of the decaying tail at bin 0 (high-occupancy mode)
    }

    public ModeAHDC() {
        this(false);
    }

    /**
     * @param highRate enable the high-occupancy extraction (tail-aware baseline, pile-up splitting, ...)
     */
    public ModeAHDC(boolean highRate) {
        this.highRate = highRate;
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
     * Tail-aware baseline estimation.
     * Fits y_i = b0 + A * exp(-t_i / TAIL_TAU) with a Ridge prior pulling b0 toward PED_QUIET, when the
     * waveform starts on the decaying tail of an earlier hit (triggered from the mean of the first
     * nBaselineSamples samples). If it triggers, it overrides the pedestal and sets tailAmp.
     */
    private void fitTailBaseline(AHDCPulse p) {
        double ped4 = 0.0;
        for (int i = 0; i < nBaselineSamples; i++) ped4 += p.samples[i];
        ped4 /= nBaselineSamples;
        p.tailAmp = 0.0;
        int effN = Math.min(p.effectiveNumberOfBins, p.numberOfBins);
        if (effN <= 0) return;

        if (ped4 > PED_QUIET + 30.0 && p.samples[0] > p.samples[Math.min(3, effN - 1)] + 10) {
            int kMin = 0;
            int maxWalk = Math.min(20, effN);
            for (int b = 1; b < maxWalk; b++) {
                if (p.samples[b] < p.samples[kMin]) {
                    kMin = b;
                }
                int lookEnd = Math.min(b + 5, effN);
                int maxAhead = p.samples[b];
                for (int j = b + 1; j < lookEnd; j++) {
                    if (p.samples[j] > maxAhead) maxAhead = p.samples[j];
                }
                if (maxAhead - p.samples[kMin] > 40 && p.samples[b] > p.samples[kMin] + 5) {
                    break;
                }
            }

            int kEnd = Math.max(3, Math.min(kMin, 14));
            int limit = Math.min(kEnd, effN - 1);
            int[] idx = new int[limit + 1];
            int count = 0;
            int last = 0;
            idx[count++] = 0;
            for (int bi = 1; bi <= limit; bi++) {
                if (p.samples[bi] <= p.samples[last] + 25) {
                    idx[count++] = bi;
                    last = bi;
                } else {
                    break;
                }
            }

            if (count >= 3) {
                double sumE = 0.0, sumE2 = 0.0, sumY = 0.0, sumEY = 0.0;
                for (int i = 0; i < count; i++) {
                    int bi = idx[i];
                    double e = Math.exp(-bi / TAIL_TAU);
                    double y = p.samples[bi];
                    sumE += e;
                    sumE2 += e * e;
                    sumY += y;
                    sumEY += e * y;
                }
                double m00 = count + TAIL_LAM;
                double m01 = sumE;
                double m11 = sumE2;
                double r0 = sumY + TAIL_LAM * PED_QUIET;
                double r1 = sumEY;
                double det = m00 * m11 - m01 * m01;
                if (Math.abs(det) > 1e-12) {
                    double b0 = (m11 * r0 - m01 * r1) / det;
                    double amp = (m00 * r1 - m01 * r0) / det;
                    if (amp > 0.0) {
                        if (b0 < 180.0 || (b0 > 340.0 && b0 <= 410.0)) {
                            b0 = Math.max(180.0, Math.min(340.0, b0));
                            amp = (m11 > 1e-12) ? Math.max(0.0, (r1 - b0 * m01) / m11) : 0.0;
                        }
                        if (amp > 15.0) {
                            p.pedestal = (float) b0;
                            p.tailAmp = amp;
                        }
                    }
                }
            }
        }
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
        
        /// --- High-occupancy mode: a pulse riding on an earlier tail has an exponential baseline
        if (highRate && p.wftype != 6 && p.numberOfBins >= nBaselineSamples + 1) {
            this.fitTailBaseline(p);
            if (p.tailAmp > 0.0) p.fittedPedestalBin = 0; // the baseline is subtracted from the first bin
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
                float pedBin = (p.tailAmp > 0.0)
                        ? (float) (p.pedestal + p.tailAmp * Math.exp(-bin / TAIL_TAU))
                        : p.pedestal;
                p.samplesCorr[bin] = Math.max(p.samples[bin] - pedBin, 0);
            }
        }

        /// --- With a tail baseline the maximum is searched on the reduced signal, as the raw maximum can be the tail itself
        if (p.tailAmp > 0.0) {
            p.binMax = 0;
            for (int bin = 1; bin < p.numberOfBins; bin++) {
                if (p.samplesCorr[bin] > p.samplesCorr[p.binMax]) p.binMax = bin;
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
                    binRise = bin; //Here we keep only the last time the signal crosses the threshold (the first one in high-occupancy mode)
                    slopeRise = p.samplesCorr[binRise+1] - p.samplesCorr[binRise];
                    if (highRate) break;
                } 
                else if (bin > 0 && p.samplesCorr[bin] < threshold && p.samplesCorr[bin+1] >= threshold) { // we enter here if p.samplesCorr[bin+1] + pdestal >= ADC_LIMIT; in that scenario, the slope is underestimated
                    binRise = bin;
                    slopeRise = p.samplesCorr[binRise] - p.samplesCorr[binRise-1]; // we extrapolate using the previous slope
                    if (highRate) break;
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
                    && (p.samplesCorr[bin+1]>0 || (highRate && bin + 1 < p.effectiveNumberOfBins))){ // high-occupancy: a sample clipped to 0 inside the signal is not the end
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
            if (p.timeOverThreshold < (highRate ? 225 : 300) && binFall > 0) this.assignValidType(4, p); // tot too small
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

    /**
     * Copies the metadata of a pulse to a sub-window pulse built from the baseline-subtracted samples.
     * The time offset is added afterwards, as for the other pulses.
     */
    private AHDCPulse copyBoundedMeta(AHDCPulse src, float[] subCorr, int effN, int binMax, int winStart, int winEnd) {
        AHDCPulse out = new AHDCPulse();
        out.id = src.id;
        out.timestamp = src.timestamp;
        out.time_ZS = src.time_ZS;
        out.pedestal = src.pedestal;
        out.tailAmp = src.tailAmp;
        out.samples = src.samples;
        out.numberOfBins = src.numberOfBins;
        out.effectiveNumberOfBins = effN;
        out.samplesCorr = subCorr;
        out.binMax = binMax;
        float sum = 0.0f;
        for (int b = winStart; b <= winEnd; b++) {
            sum += subCorr[b];
        }
        out.integral = sum;
        out.adcMax = subCorr[binMax]; // default value
        out.time = binMax*this.samplingTime;
        if (binMax - 1 >= winStart && binMax + 1 <= winEnd) {
            float[] x = {binMax-1, binMax, binMax+1};
            float[] y = {subCorr[binMax-1], subCorr[binMax], subCorr[binMax+1]};
            float[] r = parabolicInterpolation(x, y);
            out.adcMax = r[1];
            out.time = r[0]*this.samplingTime;
        }
        return out;
    }

    private void runBoundedCFA(AHDCPulse p, int winStart, int winEnd, boolean isFirstPeak) {
        float threshold = this.amplitudeFractionCFA * p.adcMax;
        if (threshold < ADC_LIMIT) {
            int binRise = -99;
            float slopeRise = 0;
            for (int bin = winStart; bin < p.binMax; bin++) {
                if (p.samplesCorr[bin] < threshold && p.samplesCorr[bin + 1] >= threshold && p.samplesCorr[bin + 1] < ADC_LIMIT) {
                    binRise = bin;
                    slopeRise = p.samplesCorr[binRise + 1] - p.samplesCorr[binRise];
                    break;
                } else if (bin > winStart && p.samplesCorr[bin] < threshold && p.samplesCorr[bin + 1] >= threshold) {
                    binRise = bin;
                    slopeRise = p.samplesCorr[binRise] - p.samplesCorr[binRise - 1];
                    break;
                }
            }
            if (binRise == -99) {
                p.leadingEdgeTime = winStart * this.samplingTime;
            } else {
                float fittedBinRise = (slopeRise == 0) ? binRise : binRise + (threshold - p.samplesCorr[binRise]) / slopeRise;
                p.leadingEdgeTime = fittedBinRise * this.samplingTime;
            }

            int binFall = -99;
            int fallLimit = isFirstPeak ? winEnd : p.numberOfBins - 1;
            for (int bin = p.binMax; bin < fallLimit; bin++) {
                if (p.samplesCorr[bin] > threshold
                        && p.samplesCorr[bin + 1] <= threshold
                        && p.samplesCorr[bin] > 0
                        && (p.samplesCorr[bin + 1] > 0 || bin + 1 < p.effectiveNumberOfBins)) {
                    binFall = bin + 1;
                    break;
                }
            }
            if (binFall != -99) {
                float slopeFall = p.samplesCorr[binFall] - p.samplesCorr[binFall - 1];
                float fittedBinFall = (slopeFall == 0) ? binFall : binFall - 1 + (threshold - p.samplesCorr[binFall - 1]) / slopeFall;
                p.trailingEdgeTime = fittedBinFall * this.samplingTime;
            } else if (isFirstPeak) {
                // the first peak is cut by the valley: extrapolate its falling edge
                double slope = (p.samplesCorr[winEnd] - p.samplesCorr[p.binMax]) / (double) Math.max(1, winEnd - p.binMax);
                double extraBins = (slope < -1e-6) ? (threshold - p.samplesCorr[winEnd]) / slope : 0.0;
                extraBins = Math.max(0.0, Math.min(extraBins, 8.0));
                p.trailingEdgeTime = ((float) (winEnd + extraBins)) * this.samplingTime;
            } else {
                p.trailingEdgeTime = (p.effectiveNumberOfBins - 1) * this.samplingTime;
            }

            p.timeOverThreshold = p.trailingEdgeTime - p.leadingEdgeTime;
            if (binRise == -99) {
                this.assignValidType(5, p);
            } else if (p.timeOverThreshold < 225) {
                this.assignValidType(4, p);
            } else {
                this.assignValidType(3, p);
            }
        } else {
            this.assignValidType(5, p);
        }
    }

    private AHDCPulse extractPeak1Bounded(AHDCPulse src, float[] corr, int p1, int v) {
        float[] sub = new float[src.numberOfBins];
        System.arraycopy(corr, 0, sub, 0, v + 1);
        AHDCPulse out = copyBoundedMeta(src, sub, v + 1, p1, 0, v);
        runBoundedCFA(out, 0, v, true);
        return out;
    }

    private AHDCPulse extractPeak2Bounded(AHDCPulse src, float[] corr, int v, int effN) {
        float[] sub = new float[src.numberOfBins];
        double vAmp = corr[v];
        int binMax2 = v;
        for (int b = v; b < effN; b++) {
            double tailEst = vAmp * Math.exp(-(b - v) / TAIL_TAU);
            sub[b] = Math.max(corr[b] - (float) tailEst, 0);
            if (sub[b] > sub[binMax2]) {
                binMax2 = b;
            }
        }
        AHDCPulse out = copyBoundedMeta(src, sub, effN, binMax2, v, effN - 1);
        runBoundedCFA(out, v, effN - 1, false);
        return out;
    }

    /**
     * Pileup detection and bounded sub-window extraction (wftype = 3), on the baseline-subtracted samples.
     * Returns null if no separated pileup peaks with a qualifying valley are found.
     */
    private List<AHDCPulse> resolvePileupWF3(AHDCPulse p) {
        float[] corr = p.samplesCorr;
        int effN = Math.min(p.effectiveNumberOfBins, p.numberOfBins);
        if (effN <= nBaselineSamples) return null;

        List<Integer> rawPeaks = new ArrayList<>();
        for (int b = nBaselineSamples; b < effN; b++) {
            if (corr[b] < 60) continue;
            int lo = Math.max(nBaselineSamples, b - 2);
            int hi = Math.min(effN - 1, b + 2);
            boolean isMax = true;
            for (int j = lo; j <= hi; j++) {
                if (corr[j] > corr[b] || (j < b && corr[j] == corr[b])) {
                    isMax = false;
                    break;
                }
            }
            if (isMax) rawPeaks.add(b);
        }

        List<Integer> peaks = new ArrayList<>();
        for (int b : rawPeaks) {
            if (peaks.isEmpty()) {
                peaks.add(b);
            } else {
                int last = peaks.get(peaks.size() - 1);
                if (b - last < 4) {
                    if (corr[b] > corr[last]) {
                        peaks.set(peaks.size() - 1, b);
                    }
                } else {
                    peaks.add(b);
                }
            }
        }
        if (peaks.size() < 2) return null;

        int bestP1 = -1, bestP2 = -1, bestV = -1;
        float bestMinPeak = -1;
        for (int k = 0; k < peaks.size() - 1; k++) {
            int cand1 = peaks.get(k);
            int cand2 = peaks.get(k + 1);
            if (cand2 - cand1 < 4) continue;
            int v = cand1 + 1;
            for (int b = cand1 + 2; b < cand2; b++) {
                if (corr[b] < corr[v]) v = b;
            }
            float minPeak = Math.min(corr[cand1], corr[cand2]);
            if (minPeak - corr[v] >= 50 && corr[v] <= 0.72 * minPeak) {
                if (minPeak > bestMinPeak) {
                    bestMinPeak = minPeak;
                    bestP1 = cand1;
                    bestP2 = cand2;
                    bestV = v;
                }
            }
        }
        if (bestP1 < 0) return null;

        List<AHDCPulse> out = new ArrayList<>();
        boolean earlyPrePulse = (bestP1 <= 5 && corr[bestP2] > corr[bestP1]);
        if (earlyPrePulse) {
            out.add(extractPeak2Bounded(p, corr, bestV, effN));
        } else {
            out.add(extractPeak1Bounded(p, corr, bestP1, bestV));
        }
        return out;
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
        
        // High-occupancy mode: split pile-up waveforms in bounded sub-windows
        List<AHDCPulse> resolved = null;
        if (highRate && pulse.wftype != 6 && pulse.wftype != 1 && pulse.binMax >= 0 && pulse.adcMax > 0) {
            resolved = this.resolvePileupWF3(pulse);
        }

        List<Pulse> output = new ArrayList<>();
        if (resolved != null) {
            for (AHDCPulse rp : resolved) {
                this.computeTimeUsingConstantFractionDiscriminator(rp);
                this.addTimeOffset(rp);
                this.fineTimeStampCorrection(timestamp, dream_clock, rp);
                output.add(rp);
            }
            return output;
        }

        //Get the time overr threshold
        this.waveformCFAprocessing(pulse);
        
        //Get the CFD time
        this.computeTimeUsingConstantFractionDiscriminator(pulse);

        // Add timeOffset
        this.addTimeOffset(pulse);
        
        // Fine timestamp correction on leadingEdgeTime
        this.fineTimeStampCorrection(timestamp, dream_clock, pulse);
        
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
                    copyIndices(wf, adc, pulses.get(i).id, i);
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
