package com.eonmux.cadetcoder.ui;

import com.eonmux.cadetcoder.config.Notices;

/**
 * Notices told on the console, each drawn as {@link OutputFormatter} draws a line of its kind.
 *
 * <p>Stateless, and so thread-safe.</p>
 */
public final class ConsoleNotices implements Notices {

    @Override
    public void success(String message) {
        OutputFormatter.printSuccess(message);
    }

    @Override
    public void warning(String message) {
        OutputFormatter.printWarning(message);
    }

    @Override
    public void error(String message) {
        OutputFormatter.printError(message);
    }
}
