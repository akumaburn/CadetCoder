package com.eonmux.cadetcoder.context;

import com.eonmux.cadetcoder.config.LoggingConfig;

import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Keeps Lucene's own start-up notices out of a command's output.
 *
 * <p>Lucene announces the storage and vectorisation implementations it picked through
 * {@code java.util.logging} at INFO, and on JDK 19 and newer that is two multi-line notices on
 * stderr the first time an index is opened -- in the middle of whatever the user actually ran.
 * They are facts about the JVM, not about the project, and nobody typing {@code search} is asking
 * for them. Warnings and errors from Lucene are untouched, and {@code --debug} keeps the lot,
 * because someone who has asked for detail should get it.</p>
 *
 * <p>Thread-safe: {@code java.util.logging} levels may be set from any thread.</p>
 */
final class LuceneNotices {

    /**
     * Held in fields, not fetched where they are configured.
     *
     * <p>{@code java.util.logging} keeps only a weak reference to a logger nobody else holds, so a
     * level set on one that is then collected is silently lost and the logger comes back at its
     * default -- and the notice would appear on the longer-running commands, because by the time
     * Lucene got round to logging it, the configured logger would have been collected and
     * recreated.</p>
     */
    private static final Logger LUCENE_LOGGER = Logger.getLogger("org.apache.lucene");
    private static final Logger LUCENE_VECTOR_LOGGER =
            Logger.getLogger("org.apache.lucene.internal.vectorization");

    private LuceneNotices() {
    }

    /**
     * Lowers Lucene's logging to warnings, unless the configuration asks for debugging output.
     *
     * @param config the configuration in force
     */
    static void quietenUnlessDebugging(LoggingConfig logging) {
        if (logging.isDebugEnabled()) {
            return;
        }
        try {
            LUCENE_LOGGER.setLevel(Level.WARNING);
            // One step further for the vectorisation provider, which reports the absence of an
            // OPTIONAL incubator module at WARNING. It is advice about a JVM launch flag this
            // program does not control, it says nothing about the user's project, and it is
            // printed on every single run. Other Lucene warnings still come through.
            LUCENE_VECTOR_LOGGER.setLevel(Level.SEVERE);
        } catch (SecurityException ignored) {
            // Log configuration is a convenience; failing to set it must not stop indexing.
        }
    }
}
