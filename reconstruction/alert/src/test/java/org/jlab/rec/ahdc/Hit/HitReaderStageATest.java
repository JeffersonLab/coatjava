package org.jlab.rec.ahdc.Hit;

import static org.junit.Assert.*;

import java.lang.reflect.Proxy;
import org.jlab.rec.alert.AlertTier1;
import org.jlab.io.base.DataEvent;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

public class HitReaderStageATest {

    // Tier-1 switch on for this class.
    @BeforeClass
    public static void tier1On() {
        AlertTier1.set(true);
    }

    @AfterClass
    public static void restoreTier1() {
        AlertTier1.set(false);
    }

    private static DataEvent emptyEventStub() {
        return (DataEvent) Proxy.newProxyInstance(
                DataEvent.class.getClassLoader(),
                new Class<?>[] { DataEvent.class },
                (proxy, method, args) -> {
                    if ("hasBank".equals(method.getName())) return false;
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    @Test
    public void testHitReaderHandlesMissingAdcBankWithoutCcdb() {
        HitReader reader = new HitReader(emptyEventStub(), null, false, null, null, null, null, null);
        assertNotNull(reader.get_AHDCHits());
        assertTrue(reader.get_AHDCHits().isEmpty());
        assertNull(reader.get_TrueAHDCHits());
    }
}
