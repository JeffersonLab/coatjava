package org.jlab.detector.helicity;

import org.jlab.io.base.DataBank;
import org.jlab.jnp.hipo4.data.Bank;

/**
 * Utilities for the Helicity Decoder board and HEL::decoder bank.
 * 
 * @author baltzell
 */
public class DecoderBoardUtil extends SequenceUtil {

    private final HelicityPattern pattern;

    DecoderBoardUtil(HelicityPattern pattern) {
        this.pattern = pattern;
    }

    /**
     * Window delay correction, for any pattern type.
     * @param bank instance of HEL::decoder from the event of interest
     * @param delayWindows number of delay windows
     * @return delay-corrected helicity for the event of interest
     */
    public int getWindowHelicity(Object bank, byte delayWindows) {
        if (delayWindows % pattern.size() != 0) {
            throw new UnsupportedOperationException("Invalid delay/pattern: "+
                    delayWindows+"/"+pattern.size());
        }
        return getWindowHelicity(
                getInt(bank,"helicityPArray"),
                (byte)getInt(bank,"polarity"),
                (byte)pattern.size(),
                delayWindows);
    }

    /**
     * @param bank the HEL::decoder bank to check
     * @return whether its pattern sequence looks good
     */
    public boolean checkPairs(Object bank) {
        return checkPairs(getInt(bank,"pairArray")); 
    }

    /**
     * @param bank the HEL::decoder bank to check
     * @return whether its pattern sequence looks good
     */
    public boolean checkPatterns(Object bank) {
        return checkPatterns(
                getInt(bank,"patternArray"), 
                (byte)pattern.size());
    }

    /**
     * @param bank the HEL::decoder bank to check
     * @return whether its helicity sequence looks good
     */
    public boolean checkHelicities(Object bank) {
        return checkHelicities(
                getInt(bank,"patternArray"), 
                getInt(bank,"helicityArray"), 
                pattern);
    }

    /**
     * @param bank the HEL::decoder bank to check
     * @return whether everything looks good 
     */
    public boolean check(Object bank) {
        boolean x = checkPairs(bank); 
        boolean y = checkPatterns(bank);
        boolean z = checkHelicities(bank);
        return x && y && z;
    }

    /**
     * Wrap different types of HIPO banks.
     * @param bank the HEL::decoder bank to access
     * @param name name of its variable to get
     * @return value of the bank variable
     */
    private int getInt(Object bank, String name) {
        return switch (bank) {
            case DataBank b -> b.getInt(name,0);
            case Bank b -> b.getInt(name,0);
            default -> throw new IllegalArgumentException();
        };
    }

    /**
     * Get a string representation of a HEL::decoder bank for human consumption.
     * @param b the HEL::decoder bank to stringify
     * @return 
     */
    public static String toString(Bank b) {
        StringBuilder s = new StringBuilder();
        s.append("Timestamp/nPair/seed: ");
        s.append(b.getLong("timestamp",0));
        s.append("/");
        s.append(b.getInt("nPair",0));
        s.append("/");
        s.append(b.getInt("helicitySeed",0));
        s.append("\nPair:      ");
        s.append(bits(b.getInt("pairArray",0)));
        s.append("\nPattern:   ");
        s.append(bits(b.getInt("patternArray",0)));
        s.append("\nHelicity:  ");
        s.append(bits(b.getInt("helicityArray",0)));
        s.append("\nHelicityP: ");
        s.append(bits(b.getInt("helicityPArray",0)));
        s.append("\nHelicityP0:");
        StringBuilder s3 = new StringBuilder();
        for (int i=31; i>=0; --i) {
            if (((b.getInt("patternArray",0)>>i)&1) == 1) {
                 s3.append((b.getInt("helicityArray",0)>>i)&1); 
            }
        }
        s.append(String.format("%32s",s3));
        s.append("\nHelicityP1:");
        StringBuilder s2 = new StringBuilder();
        for (int i=31; i>=0; --i) {
            if (((b.getInt("patternArray",0)>>i)&1) == 0) {
                 s2.append((b.getInt("helicityArray",0)>>i)&1); 
            }
        }
        s.append(String.format("%32s",s2));
        s.append("\n");
        return s.toString();
    }

}
