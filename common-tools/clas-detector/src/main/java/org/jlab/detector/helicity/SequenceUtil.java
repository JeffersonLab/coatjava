package org.jlab.detector.helicity;

import java.util.logging.Logger;

/**
 * Static methods for delay-correcting and integrity-checking the bit
 * sequences of the JLab helicity signals.
 * 
 * @author baltzell
 */
public class SequenceUtil {

    // Register size for the pseudorandom helicity generator:
    static final int RNG_REGISTER_SIZE = 30;

    // Number of wondows/bits in input sequences:
    static int SEQUENCE_LENGTH = 32;

    // Whether to invert the bits during error-checking, for debugging:
    static boolean INVERT_BITS_CHECK = false;

    /**
     * Just convert bits to string, fixed-width, left-buffered with zeroes,
     * since that doesn't seem to be included in the standard Java library.
     * @param bits
     * @return 
     */
    public static String bits(int bits) {
        StringBuilder s = new StringBuilder();
        for (int i=SEQUENCE_LENGTH-1; i>=0; --i) s.append((bits>>i)&1);
        return s.toString();
    }

    /**
     * Pattern delay correction, as specified by JLab's injector group.
     * @param patternHelicities the first helicity of the previous SEQUENCE_LENGTH patterns 
     * @param patternDelay number of patterns
     * @return delay-corrected helicity of the first window in the pattern 
     */
    public static byte getPatternHelicity(int patternHelicities, byte patternDelay) {
        int bit = patternHelicities & 1;
        if (patternDelay > 0) {
            bit = 0;
            int register = 0;
            for (int i=RNG_REGISTER_SIZE-1; i>=0; --i) {
                register = ( ((patternHelicities>>i)&1) | (register<<1) ) & 0x3FFFFFFF;
            }
            for (int i=0; i<patternDelay; ++i) {
                int bit7  = (register>>6)  & 1;
                int bit28 = (register>>27) & 1;
                int bit29 = (register>>28) & 1;
                int bit30 = (register>>29) & 1;
                bit = (bit30^bit29^bit28^bit7) & 1;
                register = ( bit | (register<<1) ) & 0x3FFFFFFF;
            }
        }
        return (byte)bit;
    }

    /**
     * Get the delay-corrected helicity.
     * @param patternHelicities the first helicity of the previous SEQUENCE_LENGTH patterns 
     * @param polarity the polarity of the current window relative to pattern start
     * @param patternLength the length of the pattern type, e.g. quartet=4
     * @param delayWindows the number of helicity windows of delay
     * @return delay-corrected helicity 
     */
    public static byte getWindowHelicity(int patternHelicities, byte polarity, byte patternLength, byte delayWindows) {
        if (delayWindows % patternLength != 0) {
            throw new UnsupportedOperationException(
                    "Delay windows (%d) isn't a multiple of pattern length (%d)!"
                    .formatted(delayWindows,patternLength));
        }
        return (byte)(polarity * getPatternHelicity(patternHelicities, (byte)(delayWindows/patternLength)));
    }

    /**
     * @param pairs the previous SEQUENCE_LENGTH windows of the pair signal
     * @return whether they're consistent with a good sequence
     */
    public static boolean checkPairs(int pairs) {
        for (int i=0; i<SEQUENCE_LENGTH-1; ++i) {
            if ( Integer.bitCount((pairs>>i) & 0x3) != 1) {
                Logger.getLogger(SequenceUtil.class.getName()).warning(() -> "Bad pairs: "+bits(pairs));
                return false;
            }
        }
        return true;
    }

    /**
     * @param patterns the previous SEQUENCE_LENGTH windows of the pattern signal
     * @param patternLength number of windows per pattern
     * @return whether they're consistent with a good pattern sequence
     */
    public static boolean checkPatterns(int patterns, byte patternLength) {
        final int mask = (1<<patternLength)-1;
        for (int i=0; i<(SEQUENCE_LENGTH-patternLength+1); ++i) {
            if (Integer.bitCount((patterns>>i) & mask) != (INVERT_BITS_CHECK?patternLength-1:1)) {
                Logger.getLogger(SequenceUtil.class.getName()).warning(() -> "Bad patterns: "+bits(patterns));
                return false;
            }
        }
        return true;
    }

    /**
     * @param patterns the previous SEQUENCE_LENGTH windows of the pattern signal
     * @param helicities the previous SEQUENCE_LENGTH windows of the helicity signal
     * @param pattern the pattern type
     * @return whether they're consistent with a good pattern sequence
     */
    public static boolean checkHelicities(int patterns, int helicities, HelicityPattern pattern) {
        for (int i=SEQUENCE_LENGTH-1; i>=0 ; i--) {
            if ( (patterns & (1<<i)) != 0) {
                final int patternStart = i;
                int patternEnd = 0;
                if (pattern.size() < patternStart+1) {
                    for (int j=i-1; j>=0; j--) {
                        if ( (patterns & (1<<j)) != 0) {
                            if (i-j != pattern.size()) return false;
                            patternEnd = j+1;
                            break;
                        }
                    }
                    if (patternEnd == 0) return false;
                }
                int mask = (1 << (patternStart-patternEnd+1)) - 1;
                int hel = (helicities >> patternEnd) & mask;
                int seq = (int)pattern.sequence() >> (pattern.size() - (patternStart-patternEnd+1));
                if ( ((hel ^ seq) & mask) != 0 && ((hel ^ ~seq) & mask) != 0 ) return false;
                i = patternEnd - 1;
            }
        }
        return true;
    }

    /**
     * Get the expected helicity for one window in a pattern, based on the
     * first window in that pattern.
     * @param firstWindow helicity of the first window in the pattern
     * @param windowIndex index of the window of interest
     * @return helicity for the given window
     */
    @Deprecated
    public static byte getQuartetWindowHelicity(byte firstWindow, byte windowIndex) {
        return (byte) ( ((windowIndex+1)/2)%2 ^ firstWindow );
    }

    /**
     * @param patterns the previous SEQUENCE_LENGTH windows of the pattern signal
     * @param helicities the previous SEQUENCE_LENGTH windows of the helicity signal
     * @param patternLength number of windows per pattern
     * @return whether the helicities are consistent with a good pattern sequence
     */
    @Deprecated
    public static boolean checkQuartetHelicities(int patterns, int helicities, byte patternLength) {
        for (int i=SEQUENCE_LENGTH-1; i>0; --i) {
            if ( ((patterns>>i)&1) == (INVERT_BITS_CHECK?0:1) ) {
                for (int j=1; j<patternLength && i-j>=0; ++j) {
                    if ( ((helicities>>(i-j))&1) != 
                            SequenceUtil.getQuartetWindowHelicity((byte)((helicities>>i)&1),(byte)j) ) {
                        Logger.getLogger(SequenceUtil.class.getName()).warning(() ->
                                "Bad pattern / helicity: "+bits(patterns)+" / "+bits(helicities));
                        return false;
                    }
                }
            }
        }
        return true;
    }

    public static void main(String[] args) {
        System.err.println(checkPairs(0b10101010101010101010101010101010));
        System.err.println(checkPatterns(0b10001000100010001000100010001000, (byte)HelicityPattern.QUARTET.size()));
        System.err.println(checkHelicities(0b10001000, 0b01101001, HelicityPattern.QUARTET));
    }

}
