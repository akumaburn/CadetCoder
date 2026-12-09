package com.eonmux.cadetcoder.logging;

/**
 * The logging package's own way onto the console: standard error, written directly.
 *
 * <p>It is also the {@link LogConsole} in force until the program binds its own, which draws the
 * same lines themed; see {@link LoggingConfiguration#bindConsole}.</p>
 *
 * <h2>Why not through the output layer</h2>
 *
 * <p>What is said here is either a problem with a log itself (a file that could not be opened, a
 * queue that was full) or the console echo of a debug line. Both would loop if they went through
 * {@code OutputFormatter}, whose error and warning lines are copied into {@link CadetLogger}'s file,
 * or through {@code UnifiedOutput}, which hands a captured line to {@link SessionLogger}: a failing
 * log would report its failure into itself. While the interactive shell runs, {@code System.err}
 * is the shell's stream, so a line written here still reaches the shell.</p>
 *
 * <p>Stateless and safe to call from any thread.</p>
 */
final class StandardError implements LogConsole {

    /** Standard error, unthemed. */
    static final LogConsole PLAIN = new StandardError();

    private StandardError() {
    }

    /**
     * Prints one line on standard error.
     *
     * @param line the text, already masked by the caller where it can carry a credential
     */
    static void printLine(String line) {
        System.err.println(line);
    }

    /**
     * Prints a rendered stack trace on standard error.
     *
     * <p>A rendered trace already ends in a line separator, so the plain console takes it as it is.
     * The shell's console is given it as a line of its own, which ends the trace with a blank line
     * there as it always has.</p>
     *
     * @param trace   the trace, already masked
     * @param console the console in force, which says whether the shell is showing it
     */
    static void printTrace(String trace, LogConsole console) {
        if (console.isInteractiveShell()) {
            System.err.println(trace);
        } else {
            System.err.print(trace);
        }
    }

    @Override
    public void error(String line) {
        printLine(line);
    }

    @Override
    public void warning(String line) {
        printLine(line);
    }

    @Override
    public void trace(String message, Mark mark) {
        printLine(message);
    }

    @Override
    public boolean isInteractiveShell() {
        return false;
    }
}
