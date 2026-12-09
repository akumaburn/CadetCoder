package com.eonmux.cadetcoder.context;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.security.SecurityValidator;
import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.util.Ticker;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;

/**
 * The engines a test opened, built over a configuration the way the program builds the run's
 * engine, and closed together when the test ends.
 *
 * <p>An engine holds the index open until it is closed, and a temporary directory holding an open
 * index cannot always be removed.</p>
 */
final class OpenedEngines implements AutoCloseable {

    private final List<ContextEngine> engines = new ArrayList<>();

    /**
     * Opens an engine over the configuration's indexing, context and logging settings and its
     * credential rules, on a ticker that does not move, so the refresh interval never passes.
     *
     * @param config the configuration, which the test may have changed first
     * @return the engine, closed by {@link #close()}
     * @throws IOException if the index cannot be opened
     */
    ContextEngine open(Configuration config) throws IOException {
        return open(config, ManualTicker.standing());
    }

    /**
     * The same, on a ticker the test moves.
     *
     * @param config the configuration, which the test may have changed first
     * @param ticker what the engine measures its refresh interval on
     * @return the engine, closed by {@link #close()}
     * @throws IOException if the index cannot be opened
     */
    ContextEngine open(Configuration config, Ticker ticker) throws IOException {
        ContextEngine engine = new ContextEngine(new ContextEngine.Settings(
                config.getIndexing(), config.getContext(), config.getLogging(),
                new SecurityValidator(config.getSecurity()), ticker));
        engines.add(engine);
        return engine;
    }

    /** Closes every engine this opened. */
    @Override
    public void close() {
        try {
            for (ContextEngine engine : engines) {
                engine.close();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            engines.clear();
        }
    }
}
