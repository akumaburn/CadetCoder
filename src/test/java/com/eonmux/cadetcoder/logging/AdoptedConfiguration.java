package com.eonmux.cadetcoder.logging;

import com.eonmux.cadetcoder.config.Configuration;

import java.lang.reflect.Field;

/**
 * Puts a configuration in front of the loggers for one test, and puts back exactly what was there,
 * including nothing at all.
 *
 * <p>The loggers are process-wide and every test class runs in one reused fork, so a configuration
 * a test leaves adopted is the one the next class logs by.</p>
 */
final class AdoptedConfiguration {

    private AdoptedConfiguration() {
    }

    /**
     * @param config the configuration the loggers follow from now on, or {@code null} for none
     * @return what they followed before, or {@code null} when nothing had been handed over
     */
    static Configuration replaceWith(Configuration config) {
        Configuration previous = LoggingConfiguration.current().orElse(null);
        set(config);
        return previous;
    }

    /** @param previous what {@link #replaceWith} returned */
    static void restore(Configuration previous) {
        set(previous);
    }

    private static void set(Configuration config) {
        try {
            Field adopted = LoggingConfiguration.class.getDeclaredField("adopted");
            adopted.setAccessible(true);
            adopted.set(null, config);
        } catch (ReflectiveOperationException unexpected) {
            throw new IllegalStateException("LoggingConfiguration no longer keeps what it adopted", unexpected);
        }
    }
}
