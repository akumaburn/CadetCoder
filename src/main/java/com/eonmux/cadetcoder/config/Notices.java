package com.eonmux.cadetcoder.config;

/**
 * How the configuration and the guards built from it tell the person what they did or refused.
 *
 * <p>Declared here, below the console that shows them, and implemented by the console; the
 * composition root hands the console's implementation to the store and the guards.</p>
 *
 * <p>Implementations are called from every command thread, so each method is safe to call from
 * any thread.</p>
 */
public interface Notices {

    /**
     * Nothing is told. {@link ConfigStore} uses it while its file is being opened, since saying
     * "Configuration loaded from ..." on every start would be noise.
     */
    Notices SILENT = new Notices() {
        @Override
        public void success(String message) {
            // Nothing is told.
        }

        @Override
        public void warning(String message) {
            // Nothing is told.
        }

        @Override
        public void error(String message) {
            // Nothing is told.
        }
    };

    /** @param message something done, such as a directory created */
    void success(String message);

    /** @param message something not done that did not stop anything working */
    void warning(String message);

    /** @param message something that failed or was refused */
    void error(String message);
}
