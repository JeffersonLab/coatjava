package org.jlab.rec.alert;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.jlab.service.ahdc.AHDCEngine;
import org.junit.After;
import org.junit.Test;

public class AlertTier1Test {

    @After
    public void reset() {
        AlertTier1.set(false);
    }

    @Test
    public void offByDefaultAndConfiguredFromYamlValue() {
        assertFalse(AlertTier1.on());
        AlertTier1.configure(" TRUE ");
        assertTrue(AlertTier1.on());
        AlertTier1.configure(null);
        assertFalse("an absent key is off, also after another configuration", AlertTier1.on());
        AlertTier1.configure("false");
        assertFalse(AlertTier1.on());
        AlertTier1.configure("yes");
        assertFalse(AlertTier1.on());
    }

    private static AHDCEngine engine() {
        return new AHDCEngine();
    }

    /** The key in the section of one engine only: the last initialised engine decides, the other one stops at its first event. */
    @Test
    public void enginesWithDifferentKeysStop() {
        AHDCEngine first = engine(), last = engine();
        Boolean a = AlertTier1.configure("true"), b = AlertTier1.configure(null);
        assertFalse(AlertTier1.agrees(first, a));
        assertTrue(first.getFatal());
        assertTrue(AlertTier1.agrees(last, b));
        assertFalse(last.getFatal());
        assertTrue("before init()", AlertTier1.agrees(last, null));

        // configured again with one value, both go on
        AHDCEngine c = engine(), d = engine();
        Boolean x = AlertTier1.configure("true"), y = AlertTier1.configure("true");
        assertTrue(AlertTier1.agrees(c, x) && AlertTier1.agrees(d, y));
    }
}
