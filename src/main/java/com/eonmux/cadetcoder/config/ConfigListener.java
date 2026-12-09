package com.eonmux.cadetcoder.config;

/**
 * Told when the configuration of a run is read and when the command line changes it.
 *
 * <p>The loggers and the console are process-wide and sit above this package, so the store cannot
 * call them; the composition root listens for it and hands each the settings.</p>
 *
 * <p>Called on the thread that opens the store or applies the command line, once each, before any
 * command runs.</p>
 */
public interface ConfigListener {

    /** Listens to nothing, for a store opened outside a run of the program. */
    ConfigListener NONE = new ConfigListener() {
        @Override
        public void read(Configuration config) {
            // Nothing listens.
        }

        @Override
        public void changed(Configuration config) {
            // Nothing listens.
        }
    };

    /**
     * Told the configuration as soon as it is read, before any problem found while reading it is
     * reported, so that whatever records those reports can follow it.
     *
     * @param config the configuration the run is held to
     */
    void read(Configuration config);

    /**
     * Told that the command line changed settings, once the directories they name exist, so that
     * the log file can follow its new location, size cap and rotation count.
     *
     * @param config the configuration, as changed
     */
    void changed(Configuration config);
}
