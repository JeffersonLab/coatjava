package org.jlab.detector.decode;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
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
        return decode(tag, format, data, 45);
    }

    private static List<DetectorDataDgtz> decode(int tag, String format, CompositeData.Data data, int crate) throws Exception {
        return decode(tag, eventBytes(tag, format, data), crate);
    }

    private static byte[] eventBytes(int tag, String format, CompositeData.Data data) throws Exception {
        var builder = new CompactEventBuilder(4096, ByteOrder.BIG_ENDIAN, true);
        builder.openBank(1, 0, DataType.BANK);
        builder.openBank(45, 0, DataType.BANK);
        builder.openBank(tag, 0, DataType.COMPOSITE);
        builder.addCompositeData(new CompositeData[]{new CompositeData(format, data)});
        builder.closeAll();
        var buffer = builder.getBuffer();
        var bytes = new byte[buffer.limit()];
        buffer.position(0);
        buffer.get(bytes);
        return bytes;
    }

    private static List<DetectorDataDgtz> decode(int tag, byte[] bytes, int crate) throws Exception {
        var event = new EvioDataEvent(ByteBuffer.wrap(bytes));
        var node = event.getStructureHandler().searchStructure(tag, 0).get(0);
        switch (tag) {
            case 57640: return CodaDecoders.getDataEntries_57640(crate, node, event);
            case 57641: return CodaDecoders.getDataEntries_57641(crate, node, event);
            case 57627: return CodaDecoders.getDataEntries_57627(crate, node, event);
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

    private static CompositeData.Data invalidPackedLength() {
        var data = new CompositeData.Data();
        header(data, 1);
        data.addUshort((short) 1);
        data.addm((byte) 1);
        data.addUchar((byte) 0);
        return data;
    }

    @Test
    public void bankIssuesAreLoggedPerCrateWithPlainNumbers() throws Exception {
        var records = new ArrayList<LogRecord>();
        var handler = new Handler() {
            @Override public void publish(LogRecord record) { records.add(record); }
            @Override public void flush() {}
            @Override public void close() {}
        };
        var logger = Logger.getLogger(CodaEventDecoder.class.getName());
        logger.addHandler(handler);
        try {
            // Crate numbers unused elsewhere, so the static issue counters start at zero.
            for (int crate : new int[]{10101, 10101, 10101, 10102})
                assertTrue(decode(57640, "c,i,l,n(s,mc)", invalidPackedLength(), crate).isEmpty());
            // Issues 1 and 2 of crate 10101 are logged, issue 3 is not; crate 10102 logs its first issue.
            assertEquals(3, records.size());
            assertEquals("Micromegas bank 57640, crate 10102: invalid packed length 1 at slot 1, channel 1 (issue count 1)",
                    records.get(2).getMessage());
            for (LogRecord record : records) {
                assertEquals(Level.WARNING, record.getLevel());
                assertNull(record.getParameters());
                assertFalse(record.getMessage().contains("57,640"));
            }

            // A payload of the wrong types is a parse failure: SEVERE, with the exception attached.
            var wrongTypes = new CompositeData.Data();
            wrongTypes.addUint(1);
            wrongTypes.addUint(3);
            wrongTypes.addUlong(8L);
            wrongTypes.addn((short) 1);
            wrongTypes.addUshort((short) 1);
            wrongTypes.addm((byte) 3);
            wrongTypes.addUchar(new byte[]{0x23, (byte) 0xa1, (byte) 0xbc});
            assertTrue(decode(57640, "i,i,l,n(s,mc)", wrongTypes, 10103).isEmpty());
            assertEquals(4, records.size());
            assertEquals(Level.SEVERE, records.get(3).getLevel());
            assertTrue(records.get(3).getThrown() instanceof ClassCastException);
            assertTrue(records.get(3).getMessage().startsWith("Micromegas bank 57640, crate 10103: invalid packed payload: "));

            // Warnings do not hide a parse failure: crate 10101 already has three warnings, so a shared
            // counter would be at 4 and 5 here; the failure must still be logged as the first of its kind.
            assertTrue(decode(57640, "i,i,l,n(s,mc)", wrongTypes, 10101).isEmpty());
            assertEquals(5, records.size());
            assertEquals(Level.SEVERE, records.get(4).getLevel());
            assertTrue(records.get(4).getMessage().endsWith("(issue count 1)"));
        } finally {
            logger.removeHandler(handler);
        }
    }

    @Test
    public void corruptFormatStringIsLoggedNotThrown() throws Exception {
        var records = new ArrayList<LogRecord>();
        var handler = new Handler() {
            @Override public void publish(LogRecord record) { records.add(record); }
            @Override public void flush() {}
            @Override public void close() {}
        };
        var logger = Logger.getLogger(CodaEventDecoder.class.getName());
        logger.addHandler(handler);
        try {
            var packed = new CompositeData.Data();
            header(packed, 1);
            packed.addUshort((short) 1);
            packed.addm((byte) 3);
            packed.addUchar(new byte[]{0x23, (byte) 0xa1, (byte) 0xbc});
            var unpacked = new CompositeData.Data();
            unpacked.addUchar((byte) 1);
            unpacked.addUint(3);
            unpacked.addUlong(8L);
            unpacked.addN(1);
            unpacked.addUshort((short) 1);
            unpacked.addN(2);
            unpacked.addUshort(new short[]{0x123, 0xabc});
            Object[][] cases = {
                {57640, "c,i,l,n(s,mc)", packed, 10201},
                {57627, "c,i,l,N(s,Ns)", unpacked, 10202},
            };
            for (Object[] c : cases) {
                int tag = (Integer) c[0];
                String format = (String) c[1];
                byte[] bytes = eventBytes(tag, format, (CompositeData.Data) c[2]);
                // The format string travels inside the bank. Change its first type from c (char) to a
                // (string): jevio then returns a null item, which the decoder used to dereference.
                int at = indexOf(bytes, format.getBytes(StandardCharsets.US_ASCII));
                assertTrue(at >= 0);
                bytes[at] = 'a';
                int before = records.size();
                assertTrue(decode(tag, bytes, (Integer) c[3]).isEmpty());
                assertEquals(before + 1, records.size());
                LogRecord record = records.get(before);
                assertEquals(Level.SEVERE, record.getLevel());
                assertTrue(record.getThrown() instanceof NullPointerException);
            }
        } finally {
            logger.removeHandler(handler);
        }
    }

    private static int indexOf(byte[] bytes, byte[] pattern) {
        outer:
        for (int i = 0; i + pattern.length <= bytes.length; i++) {
            for (int j = 0; j < pattern.length; j++) if (bytes[i + j] != pattern[j]) continue outer;
            return i;
        }
        return -1;
    }

    @Test(expected = IllegalArgumentException.class)
    public void fitterRejectsAnEmptyPulse() {
        new MVTFitter().fit((short) 256, 8, 40, new short[0], 8L, 1);
    }
}
