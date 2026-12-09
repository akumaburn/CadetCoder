package com.eonmux.cadetcoder.logging;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.config.LoggingConfig;
import com.eonmux.cadetcoder.config.UiConfig;

import java.util.Objects;
import java.util.Optional;

/**
 * The configuration as the loggers read it -- possibly not there yet -- and the console they echo
 * to.
 *
 * <h2>Why it is handed over rather than asked for</h2>
 *
 * <p>Logging runs from the first line of startup to the last line of shutdown, the way writing to
 * {@code System.err} does, so the loggers are not given their settings one caller at a time. The
 * program hands each piece over once, at start-up, through the one method that sets it:
 * {@link #bindConsole} as the program starts, {@link #adopt} as soon as the configuration has been
 * read, and {@link #adoptSession} once the command line has been applied. Until then every logger
 * treats the empty answer as "use the defaults": nothing is written to a file, debugging is off,
 * and what a logger echoes goes to standard error, unthemed.</p>
 *
 * <p>{@link #reset} puts all three back as they are before start-up, so a test starts from a known
 * state rather than from whatever the test before it handed over.</p>
 *
 * <p>Thread-safe: each piece is published through a volatile field of its own, and every logging
 * thread reads the latest one handed over. The pieces are independent, so no lock is needed
 * across them.</p>
 */
public final class LoggingConfiguration {

    private static volatile Configuration adopted;
    private static volatile LoggedSession session = LoggedSession.NONE;
    private static volatile LogConsole    console = StandardError.PLAIN;

    private LoggingConfiguration() {
    }

    /**
     * Echoes what the loggers report to the program's console from now on.
     *
     * @param programConsole the console the program draws every other line on
     */
    public static void bindConsole(LogConsole programConsole) {
        console = Objects.requireNonNull(programConsole, "programConsole");
    }

    /**
     * Logs by the run's configuration from now on.
     *
     * <p>The configuration itself is kept, not a copy, so a setting changed later in the run --
     * {@code --base-dir}, {@code --debug}, {@code config logging.logFile} -- is the one the next
     * line follows.</p>
     *
     * @param config the run's configuration
     */
    public static void adopt(Configuration config) {
        adopted = Objects.requireNonNull(config, "config");
    }

    /**
     * Names the session log after the run's session from now on.
     *
     * <p>Handed over for the reason the configuration is: the session log is written from startup
     * to shutdown. Until it is, a log is named by the time it started and counted as changing
     * nothing.</p>
     *
     * @param loggedSession the run's session as the session log sees it
     */
    public static void adoptSession(LoggedSession loggedSession) {
        session = Objects.requireNonNull(loggedSession, "loggedSession");
    }

    /**
     * Puts the loggers back as they are before start-up: no configuration, no session, and
     * standard error for a console.
     *
     * <p>For tests, which share one process and must not depend on which test ran first. The
     * program itself never calls it.</p>
     */
    public static void reset() {
        adopted = null;
        session = LoggedSession.NONE;
        console = StandardError.PLAIN;
    }

    /** @return the run's session as the session log sees it */
    static LoggedSession session() {
        return session;
    }

    /** @return the console the loggers echo to */
    static LogConsole console() {
        return console;
    }

    /**
     * The configuration in force, once it has been handed over.
     *
     * @return the configuration, or empty while the program has not read it yet
     */
    static Optional<Configuration> current() {
        return Optional.ofNullable(adopted);
    }

    /**
     * Whether the user asked for verbose output.
     *
     * @param config the configuration
     * @return whether the verbosity is at least {@code VERBOSE}; {@code false} without a UI section
     */
    static boolean isVerbose(Configuration config) {
        UiConfig ui = config.getUi();
        return ui != null
               && ui.getVerbosityLevel() >= UiConfig.VERBOSITY.VERBOSE.ordinal();
    }

    /**
     * Whether the user asked for debugging.
     *
     * @param config the configuration
     * @return whether {@code logging.debugEnabled} is set; {@code false} without a logging section
     */
    static boolean asksForDebug(Configuration config) {
        LoggingConfig logging = config.getLogging();
        return logging != null && logging.isDebugEnabled();
    }

    /**
     * Whether diagnostic lines are echoed to the console as well as written to a log.
     *
     * @param config the configuration
     * @return whether console logging is on and the output is verbose
     */
    static boolean echoesToConsole(Configuration config) {
        LoggingConfig logging = config.getLogging();
        return logging != null && logging.isConsoleLoggingEnabled() && isVerbose(config);
    }
}
