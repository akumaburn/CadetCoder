package com.eonmux.cadetcoder.error;

import com.eonmux.cadetcoder.config.LoggingConfig;
import com.eonmux.cadetcoder.logging.CadetLogger;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.FailureReason;

import java.util.Objects;

/**
 * Reports an exception that escaped a command's own error handling.
 *
 * <h2>Why there is no automatic recovery here</h2>
 *
 * <p>A repair guessed from the exception's Java type -- resetting the AI client on an
 * {@code IllegalStateException}, reloading the configuration on an {@code IOException} -- cannot
 * help, because it has nothing to do with the operation that just failed: the type of a Java
 * exception does not say which subsystem is unwell. A missing file reported by {@code read} would
 * reload the configuration; "ContextEngine has been closed" would reset the AI client.</p>
 *
 * <p>Reloading the configuration is worse than useless. Runtime flags -- {@code --read-only},
 * {@code --no-git}, {@code --model}, {@code --no-color} and the rest -- are applied to the
 * in-memory configuration and are not on disk, so re-reading the file discards them. In a session
 * that runs more than one command (the interactive shell, or {@code --script}), an unrelated
 * {@code IOException} would silently turn {@code --read-only} back off, and the next command would
 * be free to write. A safety guarantee the user asked for must not be revoked by an error
 * handler.</p>
 *
 * <p>So this reports the failure, once, and records it. Repair belongs where the fault is known:
 * {@code login} and the connector code reset the AI client themselves when the credential actually
 * changes.</p>
 *
 * <p>Thread-safe: it keeps no state of its own beyond the logging settings it reads, and the
 * logger is created once by the class loader the first time it is needed.</p>
 */
public final class FailureReporter {

    /** The logging settings, which say whether the detail is already being recorded. */
    private final LoggingConfig logging;

    /**
     * @param logging the logging settings of the run
     */
    public FailureReporter(LoggingConfig logging) {
        this.logging = Objects.requireNonNull(logging, "logging");
    }

    /**
     * Reports an exception to the user and records it in the log.
     *
     * @param e the exception to handle
     */
    public void handleException(Exception e) {
        // printError is the user-facing copy; errorToFile records it without printing a second one.
        OutputFormatter.printError(describe(e));
        LoggerHolder.LOGGER.errorToFile("Exception handled: " + e);
        if (!isDebugEnabled()) {
            // Said only when it would tell the user something they do not already have: with
            // --debug already on, the detail is being written and repeating the offer is noise.
            OutputFormatter.printInfo("Run again with --debug to record the full detail.");
        }
    }

    /**
     * Renders an exception as a line aimed at the person who ran the command.
     *
     * <p>An exception's message is usually the whole story ("Failed to push: ..."), and wrapping it
     * in a fixed lead-in only pushes the sentence to the right, so a sentence the thrower wrote is
     * shown as it is. Anything else is a reason, not a sentence, and is shown after a lead-in that
     * says the command failed: the reason {@link FailureReason} gives for a wrapper, a defect or a
     * failure with no message, and a message that is a single bare token -- Lucene and the
     * file-system exceptions report a path and nothing else. The exception's Java type is never
     * shown; it is in the log.</p>
     *
     * @param e the exception
     * @return one line of text, never {@code null}
     */
    static String describe(Exception e) {
        if (e == null) {
            return "The command failed for an unknown reason.";
        }
        String reason  = FailureReason.of(e);
        String message = e.getMessage() == null ? "" : e.getMessage().trim();
        if (reason.equals(message) && message.indexOf(' ') >= 0) {
            return message;
        }
        return "The command failed: " + reason + ".";
    }

    /** Whether the detail this would otherwise offer to record is already being recorded. */
    private boolean isDebugEnabled() {
        return logging.isDebugEnabled();
    }

    /** Creates the logger on first use; the class loader makes that safe across threads. */
    private static final class LoggerHolder {
        static final CadetLogger LOGGER = CadetLogger.getLogger(FailureReporter.class);
    }
}
