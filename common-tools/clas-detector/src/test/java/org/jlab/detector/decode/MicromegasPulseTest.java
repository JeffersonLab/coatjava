package org.jlab.detector.decode;

import java.nio.ByteOrder;
import java.util.List;
import org.jlab.coda.jevio.CompactEventBuilder;
import org.jlab.coda.jevio.CompositeData;
import org.jlab.coda.jevio.DataType;
import org.jlab.io.evio.EvioDataEvent;
import org.junit.Test;
import static org.junit.Assert.*;

public class MicromegasPulseTest {
    private static void header(CompositeData.Data data, int channels) {
        data.addUchar((byte) 1);
        data.addUint(3);
        data.addUlong(8L);
        data.addn((short) channels);
    }

    private static List<DetectorDataDgtz> decode(int tag, String format, CompositeData.Data data) throws Exception {
        var builder = new CompactEventBuilder(4096, ByteOrder.BIG_ENDIAN, true);
        builder.openBank(1, 0, DataType.BANK);
        builder.openBank(45, 0, DataType.BANK);
        builder.openBank(tag, 0, DataType.COMPOSITE);
        builder.addCompositeData(new CompositeData[]{new CompositeData(format, data)});
        builder.closeAll();
        var event = new EvioDataEvent(builder.getBuffer());
        var node = event.getStructureHandler().searchStructure(tag, 0).get(0);
        switch (tag) {
            case 57640: return CodaDecoders.getDataEntries_57640(45, node, event);
            case 57641: return CodaDecoders.getDataEntries_57641(45, node, event);
            case 57627: return CodaDecoders.getDataEntries_57627(45, node, event);
            default: throw new IllegalArgumentException("Unknown format");
        }
    }

    @Test
    public void emptyAndInvalidPackedLengthsLeaveValidNeighbor() throws Exception {
        for (int tag : new int[]{57640, 57641}) {
            var data = new CompositeData.Data();
            header(data, 3);
            for (int channel = 1; channel <= 3; channel++) {
                data.addUshort((short) channel);
                if (tag == 57641) {
                    data.addm((byte) 1);
                    data.addUchar((byte) 0);
                }
                int length = channel == 3 ? 3 : channel - 1;
                data.addm((byte) length);
                if (length == 1) data.addUchar((byte) 0);
                if (length == 3) data.addUchar(new byte[]{0x23, (byte) 0xa1, (byte) 0xbc});
            }
            String format = tag == 57641 ? "c,i,l,n(s,m(c,mc))" : "c,i,l,n(s,mc)";
            var decoded = decode(tag, format, data);
            assertEquals(1, decoded.size());
            assertEquals(3, decoded.get(0).getDescriptor().getChannel());
            assertArrayEquals(new short[]{0x123, 0xabc}, decoded.get(0).getADCData(0).getPulseArray());
        }
    }

    @Test
    public void unsignedPackedCountAllowsLongPulse() throws Exception {
        var data = new CompositeData.Data();
        header(data, 1);
        data.addUshort((short) 1);
        data.addm((byte) 132);
        data.addUchar(new byte[132]);
        var decoded = decode(57640, "c,i,l,n(s,mc)", data);
        assertEquals(1, decoded.size());
        assertEquals(88, decoded.get(0).getADCData(0).getPulseSize());
    }

    @Test
    public void truncatedPackedCountKeepsCompletePrefix() throws Exception {
        var data = new CompositeData.Data();
        header(data, 2);
        data.addUshort((short) 1);
        data.addUchar(new byte[]{2, 0x23, 0x01});
        data.addUshort((short) 2);
        data.addUchar(new byte[]{12, 0x45, 0x03});
        var decoded = decode(57640, "c,i,l,n(s,3c)", data);
        assertEquals(1, decoded.size());
        assertArrayEquals(new short[]{0x123}, decoded.get(0).getADCData(0).getPulseArray());
    }

    @Test
    public void emptyUnpackedPulseLeavesValidNeighbor() throws Exception {
        var data = new CompositeData.Data();
        data.addUchar((byte) 1);
        data.addUint(3);
        data.addUlong(8L);
        data.addN(2);
        data.addUshort((short) 1);
        data.addN(0);
        data.addUshort((short) 2);
        data.addN(2);
        data.addUshort(new short[]{0x123, 0xabc});
        var decoded = decode(57627, "c,i,l,N(s,Ns)", data);
        assertEquals(1, decoded.size());
        assertEquals(2, decoded.get(0).getDescriptor().getChannel());
        assertArrayEquals(new short[]{0x123, 0xabc}, decoded.get(0).getADCData(0).getPulseArray());
    }

    @Test(expected = IllegalArgumentException.class)
    public void fitterRejectsAnEmptyPulse() {
        new MVTFitter().fit((short) 256, 8, 40, new short[0], 8L, 1);
    }
}
