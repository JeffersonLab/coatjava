package org.jlab.detector.pulse;

import java.util.List;
import org.junit.Test;
import org.jlab.jnp.hipo4.data.Bank;
import org.jlab.jnp.hipo4.data.Schema;
import static org.junit.Assert.*;

/**
 * Unit tests for {@link ModeAHDC}: the high-occupancy mode (constructor argument true) and the unchanged default mode.
 */
public class ModeAHDCTest {

    private static Pulse single(int id, long timestamp, short[] wf) {
        List<Pulse> pulses = new ModeAHDC(true).extract(null, id, timestamp, 0L, wf);
        assertEquals(1, pulses.size());
        return pulses.get(0);
    }

    private static short[] makeCleanPulse(int len, double ped, int peakBin, double amp) {
        short[] wf = new short[len];
        for (int i = 0; i < len; i++) {
            double sig = 0.0;
            if (i >= 5) {
                double dx = (i - peakBin) / 2.2;
                sig = amp * Math.exp(-0.5 * dx * dx);
                if (sig < 2.0) sig = 0.0;
            }
            wf[i] = (short) Math.round(ped + sig);
        }
        return wf;
    }

    private static short[] makeDecayingTailPulse(int len, double b0, double tailAmp, double tau,
            int sigStart, int peakBin, double sigAmp) {
        short[] wf = new short[len];
        for (int i = 0; i < len; i++) {
            double val = b0 + tailAmp * Math.exp(-i / tau);
            if (i >= sigStart) {
                double dx = (i - peakBin) / 2.2;
                double sig = sigAmp * Math.exp(-0.5 * dx * dx);
                if (sig >= 2.0) val += sig;
            }
            wf[i] = (short) Math.round(val);
        }
        return wf;
    }

    @Test
    public void testShortWaveformIsInvalid() {
        // the stock pedestal is kept for invalid waveforms
        short[] wf = {300, 300, 300};
        Pulse p = single(0, 0L, wf.clone());
        assertEquals(6, p.wftype);
        assertEquals(300.0f, p.pedestal, 0.0f);
    }

    @Test
    public void testTailfitRecoversBaselineAndClosesToTDeficit() {
        double b0 = 260.1;
        double tailAmp = 240.0;
        double tau = 5.75;
        short[] wfTail = makeDecayingTailPulse(32, b0, tailAmp, tau, 8, 13, 600.0);
        short[] wfClean = new short[32];
        for (int i = 0; i < 32; i++) {
            double sig = (i >= 8) ? 600.0 * Math.exp(-0.5 * Math.pow((i - 13) / 2.2, 2)) : 0.0;
            if (sig < 2.0) sig = 0.0;
            wfClean[i] = (short) Math.round(b0 + sig);
        }

        // The tail fit recovers b0 ~ 260.1 and restores adcMax / ToT close to the clean pulse
        ModeAHDC onExt = new ModeAHDC(true);
        Pulse cleanPulse = onExt.extract(null, 0, 0L, 0L, wfClean.clone()).get(0);
        Pulse onPulse = onExt.extract(null, 0, 0L, 0L, wfTail.clone()).get(0);

        assertEquals(0, onPulse.wftype);
        assertEquals(b0, onPulse.pedestal, 10.0);
        assertEquals(cleanPulse.adcMax, onPulse.adcMax, 12.0f);
        assertEquals(cleanPulse.timeOverThreshold, onPulse.timeOverThreshold, 25.0f);
        assertTrue(onPulse.constantFractionTime > 0.0f);
    }

    @Test
    public void testTailfitRidgePreventsCollapseOnShortWindow() {
        // Only 4 decaying bins before the pulse rises at bin 4
        short[] wf = makeDecayingTailPulse(28, 260.1, 160.0, 5.75, 4, 9, 650.0);
        Pulse p = single(0, 0L, wf);
        assertTrue("Ridge prior must keep b0 >= 180", p.pedestal >= 180.0f);
        assertTrue("Ridge prior must prevent b0 collapse", Math.abs(p.pedestal - 260.1f) < 35.0f);
    }

    @Test
    public void testEarlyRiseUsesStockPedestal() {
        // Quiet 260 in bins 0..2, signal starts rising at bin 3 with realistic >=5-bin FWHM
        short[] wf = {
            260, 262, 261, 410, 680, 900, 880, 820, 720, 610,
            490, 380, 310, 275, 260, 260, 260, 260, 260, 260
        };

        Pulse pOn = single(0, 0L, wf.clone());
        assertEquals(261.0f, pOn.pedestal, 2.0f);
        assertEquals(0, pOn.wftype);
    }

    @Test
    public void testFirstCrossing() {
        // Steep rise: binMax-1 is below threshold, binMax crosses threshold; realistic >=5-bin FWHM
        short[] steepWf = {
            260, 260, 260, 260, 260, 260, 270, 860, 820, 760,
            690, 610, 520, 430, 350, 290, 265, 260, 260, 260
        };

        Pulse pFc = single(0, 0L, steepWf.clone());
        assertEquals(0, pFc.wftype);
        assertTrue(pFc.leadingEdgeTime > 6 * 48.0f && pFc.leadingEdgeTime < 7 * 48.0f + 10.0f);

        // Multiple upward crossings before the peak: the first crossing is used
        short[] doubleCross = {
            260, 260, 260, 260, 260, 620, 480, 680, 860, 820,
            740, 650, 540, 420, 330, 275, 260, 260, 260, 260
        };
        Pulse pDoubleFc = single(0, 0L, doubleCross.clone());
        assertTrue("first crossing should yield a leadingEdgeTime in the early rise",
                pDoubleFc.leadingEdgeTime < 6 * 48.0f);
    }

    @Test
    public void testFallClipFix() {
        // Sample right after the threshold crossing drops slightly below pedestal (258 < 260 -> clipped to 0),
        // while effectiveNumberOfBins extends beyond it (bins 13..16 non-zero).
        short[] wf = {
            260, 260, 260, 260, 260, 340, 560, 760, 740, 700,
            640, 540, 258, 262, 261, 260, 260, 0, 0, 0
        };

        Pulse pFixed = single(0, 0L, wf.clone());
        assertEquals(0, pFixed.wftype);
        assertTrue("Fixed trailingEdgeTime should cross between bin 11 and 12",
                pFixed.trailingEdgeTime > 11 * 48.0f && pFixed.trailingEdgeTime <= 12 * 48.0f);
        assertTrue(pFixed.timeOverThreshold >= 225.0f);
    }

    @Test
    public void testPileupBounded() {
        // Two genuine peaks: Peak 1 at bin 9, valley at bin 12, Peak 2 at bin 17.
        // The valley stays above half-max of Peak 1 to exercise falling-edge extrapolation too.
        short[] wf = {
            260, 260, 260, 260, 260, 270, 350, 520, 660, 720,
            640, 560, 490, 550, 690, 860, 980, 1020, 910, 720,
            520, 380, 300, 265, 260, 260, 260, 260, 260, 260
        };

        // Peak 1 bounded by the valley, wftype 3
        Pulse p1 = single(4, 0L, wf.clone());
        assertEquals(4, p1.id);
        assertEquals(3, p1.wftype);
        assertEquals(9 * 48.0f, p1.time, 2.0f); // parabolic peak time, as in the stock algorithm
        assertTrue("Extrapolated ToT must not falsely drop < 225", p1.timeOverThreshold >= 225.0f);
        assertTrue(p1.constantFractionTime > 0.0f);
    }

    @Test
    public void testEarlyPrePulsePileupVsMainPeak() {
        // Early pre-pulse at bin 5, valley at bin 7, main peak at bin 13
        short[] wf = {
            260, 260, 260, 260, 360, 420, 350, 280, 340, 490,
            680, 860, 960, 1000, 980, 860, 680, 500, 360, 290,
            265, 260, 260, 260, 260, 260, 260, 260, 260, 260
        };

        Pulse p = single(2, 0L, wf.clone());
        assertEquals(3, p.wftype);
        assertEquals(13 * 48.0f, p.time, 48.0f);
        assertTrue(p.adcMax > 650.0f);
    }

    @Test
    public void testBankUpdateWritesOneRowPerWaveform() {
        final int nSamples = 30;
        Schema.SchemaBuilder wfBuilder = new Schema.SchemaBuilder("AHDC::wf", 22400, 1);
        wfBuilder.addEntry("sector", "B", "sector");
        wfBuilder.addEntry("layer", "B", "layer");
        wfBuilder.addEntry("component", "S", "component");
        wfBuilder.addEntry("order", "B", "order");
        wfBuilder.addEntry("timestamp", "L", "timestamp");
        for (int s = 1; s <= nSamples; s++) {
            wfBuilder.addEntry("s" + s, "S", "sample");
        }
        wfBuilder.addEntry("time", "I", "time_ZS");
        Schema wfSchema = wfBuilder.build();

        Schema.SchemaBuilder adcBuilder = new Schema.SchemaBuilder("AHDC::adc", 22400, 2);
        adcBuilder.addEntry("sector", "B", "sector");
        adcBuilder.addEntry("layer", "B", "layer");
        adcBuilder.addEntry("component", "S", "component");
        adcBuilder.addEntry("order", "B", "order");
        adcBuilder.addEntry("windex", "S", "windex");
        adcBuilder.addEntry("ADC", "I", "ADC");
        adcBuilder.addEntry("time", "F", "time");
        adcBuilder.addEntry("leadingEdgeTime", "F", "leadingEdgeTime");
        adcBuilder.addEntry("timeOverThreshold", "F", "timeOverThreshold");
        adcBuilder.addEntry("constantFractionTime", "F", "constantFractionTime");
        adcBuilder.addEntry("integral", "I", "integral");
        adcBuilder.addEntry("ped", "F", "ped");
        adcBuilder.addEntry("wfType", "S", "wfType");
        Schema adcSchema = adcBuilder.build();

        Bank wfBank = new Bank(wfSchema, 2);
        Bank adcBank = new Bank(adcSchema, 0);

        // Row 0: pileup waveform on component 101
        short[] pileupWf = {
            260, 260, 260, 260, 260, 270, 360, 540, 680, 740,
            620, 460, 320, 420, 620, 820, 960, 1000, 880, 680,
            480, 340, 280, 260, 260, 260, 260, 260, 260, 260
        };
        wfBank.putByte(0, 0, (byte) 1);
        wfBank.putByte(1, 0, (byte) 11);
        wfBank.putShort(2, 0, (short) 101);
        wfBank.putByte(3, 0, (byte) 0);
        wfBank.putLong("timestamp", 0, 10L);
        wfBank.putInt("time", 0, 0);
        for (int s = 0; s < nSamples; s++) {
            wfBank.putShort(5 + s, 0, pileupWf[s]);
        }

        // Row 1: clean waveform on component 202
        short[] cleanWf = makeCleanPulse(nSamples, 260.0, 12, 750.0);
        wfBank.putByte(0, 1, (byte) 1);
        wfBank.putByte(1, 1, (byte) 22);
        wfBank.putShort(2, 1, (short) 202);
        wfBank.putByte(3, 1, (byte) 0);
        wfBank.putLong("timestamp", 1, 20L);
        wfBank.putInt("time", 1, 0);
        for (int s = 0; s < nSamples; s++) {
            wfBank.putShort(5 + s, 1, cleanWf[s]);
        }

        new ModeAHDC(true).update(nSamples, null, wfBank, adcBank);

        assertEquals(2, adcBank.getRows());
        assertEquals(101, adcBank.getShort("component", 0));
        assertEquals(0, adcBank.getShort("windex", 0));
        assertEquals(202, adcBank.getShort("component", 1));
        assertEquals(1, adcBank.getShort("windex", 1));
    }

    @Test
    public void testTailSaturationPreservesWfType1() {
        // Tail-riding saturated pulse: raw plateau 3660 > ADC_LIMIT (3600), while the tail-subtracted
        // sample at plateau bin 9..13 has pedBin ~ 340..385 so (3660 - pedBin) < (ADC_LIMIT - b0 = 3340).
        double b0 = 260.0;
        double tau = 5.75;
        short[] wf = new short[32];
        for (int i = 0; i < 32; i++) {
            double tail = b0 + 600.0 * Math.exp(-i / tau);
            double v = tail;
            if (i >= 8 && i <= 14) {
                v = 3660.0;
            } else if (i > 14 && i < 22) {
                v = Math.max(tail, 3660.0 - 420.0 * (i - 14));
            }
            wf[i] = (short) Math.round(v);
        }

        Pulse p = single(0, 0L, wf);
        assertEquals("Saturated tail-riding waveform must keep wfType=1", 1, p.wftype);
    }

    @Test
    public void testBoundedCFAClassifiesShortPileupFragment() {
        // Two-peak pileup where Peak 1 is narrow (<225 ns ToT) -> wfType=4 (not wfType=3)
        short[] narrowFirst = {
            260, 260, 260, 260, 260, 260, 270, 500, 720, 480,
            300, 520, 820, 1020, 960, 840, 680, 520, 380, 300,
            265, 260, 260, 260, 260, 260, 260, 260, 260, 260
        };
        Pulse p = single(0, 0L, narrowFirst);
        assertEquals("Short <225 ns bounded pileup fragment must become wfType=4", 4, p.wftype);
    }

    @Test
    public void testDefaultModeUnchanged() {
        // The default constructor keeps the stock algorithm: no tail model, no pile-up splitting,
        // last threshold crossing, ToT cut at 300 ns.
        ModeAHDC stock = new ModeAHDC();

        // Pile-up waveform: a single pulse, not split
        short[] pileup = {
            260, 260, 260, 260, 260, 270, 350, 520, 660, 720,
            640, 560, 490, 550, 690, 860, 980, 1020, 910, 720,
            520, 380, 300, 265, 260, 260, 260, 260, 260, 260
        };
        List<Pulse> out = stock.extract(null, 4, 0L, 0L, pileup.clone());
        assertEquals(1, out.size());
        assertNotEquals(3, out.get(0).wftype);
        assertEquals(1020.0f - 260.0f, out.get(0).adcMax, 10.0f);

        // Tail-riding waveform: the pedestal is the minimum before the maximum, not the tail fit
        short[] tail = makeDecayingTailPulse(32, 260.1, 240.0, 5.75, 8, 13, 600.0);
        Pulse pt = stock.extract(null, 0, 0L, 0L, tail.clone()).get(0);
        short min = Short.MAX_VALUE;
        for (int i = 0; i <= 13; i++) min = (short) Math.min(min, tail[i]);
        assertEquals(min, pt.pedestal, 5.0f);

        // Multiple upward crossings before the peak: the last crossing is used
        short[] doubleCross = {
            260, 260, 260, 260, 260, 620, 480, 680, 860, 820,
            740, 650, 540, 420, 330, 275, 260, 260, 260, 260
        };
        Pulse pd = stock.extract(null, 0, 0L, 0L, doubleCross.clone()).get(0);
        assertTrue(pd.leadingEdgeTime > 6 * 48.0f);
    }
}
