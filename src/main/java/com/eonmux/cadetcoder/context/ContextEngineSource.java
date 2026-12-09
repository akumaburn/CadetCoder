package com.eonmux.cadetcoder.context;

import java.io.IOException;

/**
 * Where the run's {@link ContextEngine} comes from.
 *
 * <p>Opening the engine opens, and may build, the index on disk, so it is opened by the first
 * search or reindex that needs it rather than by every run.</p>
 */
@FunctionalInterface
public interface ContextEngineSource {

    /**
     * The run's engine, opened now if nothing opened it before.
     *
     * @return the engine
     * @throws IOException if the index cannot be opened
     */
    ContextEngine open() throws IOException;

    /**
     * An engine opened by the first caller and handed to every caller after; an open that fails
     * is tried again by the next caller.
     *
     * @param settings what the engine indexes and searches by
     * @return the source
     */
    static ContextEngineSource onFirstUse(ContextEngine.Settings settings) {
        return new OpenedOnFirstUse(settings);
    }
}
