package org.jlab.rec.alert;

import java.util.logging.Logger;
import org.jlab.clas.reco.ReconstructionEngine;

/**
 * Switch of the ALERT high-occupancy ("tier-1") reconstruction, off by default so that the stock ALERT output is
 * unchanged. It is set by the engine configuration key {@code hcTier1: "true"} in the global section of the YAML, so that the
 * AHDC, ATOF and ALERT engines agree; each of these engines applies the key at the start of {@code init()}.
 * The switch is process-wide because the engines share the reconstruction classes that read it. An engine whose own key differs
 * from the switch, i.e. from the engine initialised last, stops with an error at its first event ({@link #agrees}).
 */
public final class AlertTier1 {

    /** Engine configuration key of the switch. */
    public static final String YAML_KEY = "hcTier1";

    private static final Logger LOGGER = Logger.getLogger(AlertTier1.class.getName());

    private static volatile boolean enabled = false;

    private AlertTier1() {}

    /** True when the tier-1 reconstruction is enabled. */
    public static boolean on() {
        return enabled;
    }

    /**
     * Applies an engine configuration value of {@link #YAML_KEY}.
     * @param value "true" enables the switch, any other value and null (key absent) disable it
     * @return the setting of the engine, to be passed to {@link #agrees}
     */
    public static boolean configure(String value) {
        enabled = value != null && Boolean.parseBoolean(value.trim());
        return enabled;
    }

    /**
     * Whether the switch still has the setting of this engine. If not, another ALERT engine of the process was configured with a
     * different value: logs a SEVERE message once and stops the engine ({@code setFatal}).
     * @param own the value {@link #configure} returned to the engine, null before {@code init()}
     */
    public static boolean agrees(ReconstructionEngine engine, Boolean own) {
        if (own == null || own == enabled) return true;
        if (!engine.getFatal()) {
            LOGGER.severe(engine.getClass().getSimpleName() + ": " + YAML_KEY + " is " + own + " here but " + enabled
                    + " in another ALERT engine; set it once in the global section of the YAML. Engine stopped");
            engine.setFatal();
        }
        return false;
    }

    /** Sets the switch directly; a test hook, engines use {@link #configure}. */
    public static void set(boolean value) {
        enabled = value;
    }
}
