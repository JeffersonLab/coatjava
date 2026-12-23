package org.jlab.detector.decode;

public interface IFADCFitter {

    public record Peek (float t0, float adc, float ped, float width, float tmax, float adcmax) {};

    public static class Peak { 
        public int     t0, adc, ped, pedsum;
        public int     pulsePeakValue, pulsePeakPosition, pulseWidth;
        public void zero() {
            pedsum=0; t0=0; adc=0; ped=0;
            pulsePeakValue=0; pulsePeakPosition=0; pulseWidth=0;
        }
    }

    public Peak[] fit(int nsa, int nsb, int tet, int pedr, short[] pulse);

}
