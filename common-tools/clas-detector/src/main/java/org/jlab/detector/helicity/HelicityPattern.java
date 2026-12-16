package org.jlab.detector.helicity;

/**
 * This is the same numbering/naming convention used by CEBAF's EPICS
 * variable HELPATTERNd, the helicity board manual, and in our CCDB
 * table /runcontrol/helicity.
 *
 * @author baltzell
 */
public enum HelicityPattern {
	
    UDF           (-1 ),
    PAIR          ( 0 ),
    QUARTET       ( 1 ),
    OCTET         ( 2 ),
    TOGGLE        ( 3 ),
    THUEMORSE32   ( 4 ),
    OCTOQUAD      ( 5 ),
    THUEMORSE64   ( 8 ),
    SIXTEENQUAD   ( 9 ),
    THIRTYTWOPAIR ( 10 );

    private final int value;
    private final int length;
    private final long sequence;

    private HelicityPattern(int value) {
        this.value = value;
        switch (this) {
            case PAIR:
                length = 2;
                sequence = 0b10;
                break;
            case QUARTET:
                length = 2;
                sequence = 0b1001;
                break;
            case OCTET:
                length = 8;
                sequence = 0b10010110;
                break;
            case TOGGLE:
                length = 2;
                sequence = 0b10;
                break;
            case THUEMORSE32:
                length = 32;
                sequence = 0b01101001100101101001011001101001;
                break;
            case OCTOQUAD:
                length = 32;
                sequence = 0b10011001100110010110011001100110;
                break;
            case THUEMORSE64:
                length = 64;
                sequence = 0b1001011001101001011010011001011001101001100101101001100101101001L;
                break;
            case SIXTEENQUAD:
                length = 64;
                sequence = 0b1001100101100110100110010110011010011001011001101001100101100110L;
                break;
            case THIRTYTWOPAIR:
                length = 64;
                sequence = 0b1010101010101010101010101010101010101010101010101010101010101010L;
                break;
            default:
                length = 0;
                sequence = 0;
                break;
        }
    }

    public byte value() {
        return (byte)value;
    }

    public int size() {
        return length;
    }

    public long sequence() {
        return sequence;
    }
    
    public static HelicityPattern create(byte value) {
        for(HelicityPattern hp: HelicityPattern.values()) {
            if (hp.value() == value) return hp;
        }
        return UDF;
    }

}

