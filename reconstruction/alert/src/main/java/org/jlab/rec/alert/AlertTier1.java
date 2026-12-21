package org.jlab.rec.alert;

/**
 * Switch of the ALERT high-occupancy ("tier-1") reconstruction, off by default so that the stock ALERT output is
 * unchanged. It is set by the engine configuration key {@code hcTier1: "true"}, normally in the global section of the
 * YAML so that the AHDC, ATOF and ALERT engines agree; each of these engines applies the key at the start of
 * {@code init()}. The switch is process-wide because the engines share the reconstruction classes that read it.
 */
public final class AlertTier1 {

    /** Engine configuration key of the switch. */
    public static final String YAML_KEY = "hcTier1";

    private static volatile boolean enabled = false;

    private AlertTier1() {}

    /** True when the tier-1 reconstruction is enabled. */
    public static boolean on() {
        return enabled;
    }

    /**
     * Applies an engine configuration value of {@link #YAML_KEY}.
     * @param value "true" enables the switch, any other value disables it; null (key absent) leaves it unchanged
     */
    public static void configure(String value) {
        if (value != null) enabled = Boolean.parseBoolean(value.trim());
    }

    /** Sets the switch directly; a test hook, engines use {@link #configure}. */
    public static void set(boolean value) {
        enabled = value;
    }
}
