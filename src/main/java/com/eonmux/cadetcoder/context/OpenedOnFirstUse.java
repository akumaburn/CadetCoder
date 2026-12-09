package com.eonmux.cadetcoder.context;

import java.io.IOException;
import java.util.Objects;

/**
 * The run's {@link ContextEngine}, opened the first time something asks for it.
 *
 * <p>Thread-safe: the engine is opened at most once, under this object's monitor.</p>
 */
final class OpenedOnFirstUse implements ContextEngineSource {

    private final ContextEngine.Settings settings;
    private ContextEngine                opened;

    /** @param settings what the engine indexes and searches by */
    OpenedOnFirstUse(ContextEngine.Settings settings) {
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    @Override
    public synchronized ContextEngine open() throws IOException {
        if (opened == null) {
            opened = new ContextEngine(settings);
        }
        return opened;
    }
}
