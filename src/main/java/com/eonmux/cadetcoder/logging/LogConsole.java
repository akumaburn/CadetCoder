package com.eonmux.cadetcoder.logging;

/**
 * The console the loggers echo to: an error or warning a logger reports, and the lines of the
 * verbose trace.
 *
 * <p>Declared here, below the console device, and implemented by it, so that a logged error is
 * themed and classified like every other error the user sees while the console device itself
 * copies its lines into these logs. The program binds its implementation once, at start-up,
 * through {@link LoggingConfiguration#bindConsole}; until then the lines go to standard error,
 * unthemed.</p>
 *
 * <p>Implementations are called from every thread that logs, so each method is safe to call from
 * any thread.</p>
 */
public interface LogConsole {

    /** The marker a trace line carries, which is also what a reader scanning the trace looks for. */
    enum Mark {
        /**
         * Unmarked, like every other notice the program prints: "this is information" is the one
         * thing a trace line's own text always says already.
         */
        NONE,
        SUCCESS,
        WARNING,
        ERROR
    }

    /** @param line an error a logger reports, as one line; it must not carry a marker of its own */
    void error(String line);

    /** @param line a warning a logger reports, as one line; it must not carry a marker of its own */
    void warning(String line);

    /**
     * Writes one line of the verbose trace, as ordinary program output, so a worker's trace is
     * collected with the rest of that worker's output. An error line goes to standard error.
     *
     * @param message the text, which must not carry a marker of its own
     * @param mark    the marker it carries; {@link Mark#NONE} sets it in, as a detail of the line
     *                above it
     */
    void trace(String message, Mark mark);

    /**
     * @return whether the interactive shell is showing the console now, which takes a stack trace
     *         as a line of its own
     */
    boolean isInteractiveShell();
}
