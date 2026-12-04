package org.jlab.detector.helicity;

/**
 *
 * @author baltzell
 */
public final class HelPattern {
    
    public static final HelPattern QUARTET = new HelPattern(4,0b0110, 1);
    public static final HelPattern THUEMORSE32 = new HelPattern(32,0b01101001100101101001011001101001,4);

    protected int epics;
    protected int length;
    protected long sequence;

    /**
     * @param epics the CEBAF EPICS integer representation
     * @param length the window length of this pattern
     * @param sequence the base sequence for this pattern
     */
    private HelPattern(int length, long sequence, int epics) {
        this.length = length;
        this.sequence = sequence;
        this.epics = epics;
    }

    /**
     * @param firstHelicity helicity of the first window in the pattern
     * @param windowOffset the index/offset of the window in question
     * @return the helicity of the window in question
     */
    public byte getHelicity(byte firstHelicity, int windowOffset) {
        return (byte) ( (sequence >> windowOffset) & 1 ^ firstHelicity );
    }
}