package org.jlab.detector.helicity;

/**
 *
 * @author baltzell
 */
public class HelPattern {
    
    public static final HelPattern QUARTET = new HelPattern("QUARTET",1,4,0b0110);
    public static final HelPattern THUEMORSE32 = new HelPattern("THUEMORSE32",4,32,0b01101001100101101001011001101001);

    protected String name;
    protected int epics;
    protected int length;
    protected long sequence;

    private HelPattern(String name, int epics, int length, long sequence) {
        this.name = name;
        this.epics = epics;
        this.length = length;
        this.sequence = sequence;
    }

    public byte getHelicity(byte firstHelicity, int index) {
        return (byte)((sequence>>index)&1 ^ firstHelicity );
    }
}