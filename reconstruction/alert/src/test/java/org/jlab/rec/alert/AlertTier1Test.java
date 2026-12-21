package org.jlab.rec.alert;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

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
        assertTrue("an absent key leaves the switch unchanged", AlertTier1.on());
        AlertTier1.configure("false");
        assertFalse(AlertTier1.on());
        AlertTier1.configure("yes");
        assertFalse(AlertTier1.on());
    }
}
