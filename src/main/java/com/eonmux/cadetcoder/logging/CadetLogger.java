package com.eonmux.cadetcoder.logging;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.security.SecretRedactor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.LocalDateTime;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Custom logger implementation that sends errors to console and everything else to file.
 * This wraps SLF4J logger and adds file logging capability.
 *
 * <p>The file itself belongs to {@link LogFileWriter}, which there is exactly one of: a logger is a
 * named front end onto the shared log, not an owner of it.</p>
 *
 * <p>Thread-safe: instances are shared through a concurrent cache and hold no mutable state.</p>
 */
public final class CadetLogger {

    private static final ConcurrentHashMap<String, CadetLogger> loggerCache = new ConcurrentHashMap<>();

    private final Logger logger;

    private CadetLogger(Class<?> clazz) {
        this.logger = LoggerFactory.getLogger(clazz);
    }

    private CadetLogger(String name) {
        this.logger = LoggerFactory.getLogger(name);
    }

    /**
     * Points file logging at whatever the configuration now names.
     *
     * <p>Called after a configuration change: {@code logging.logFile}, {@code logging.maxLogSize}
     * and {@code logging.maxLogFiles} are all settable at runtime, and the shared writer resolves
     * its destination once.</p>
     */
    public static void reopenLogFile() {
        LogFileWriter.reopen();
    }

    /**
     * The logger named for a class, shared by every caller that asks for the same class.
     *
     * @param clazz the class whose name the logger carries
     * @return the logger
     */
    public static CadetLogger getLogger(Class<?> clazz) {
        String key = clazz.getName();
        return loggerCache.computeIfAbsent(key, k -> new CadetLogger(clazz));
    }

    /**
     * The logger of a given name, shared by every caller that asks for the same name.
     *
     * @param name the name the logger carries
     * @return the logger
     */
    public static CadetLogger getLogger(String name) {
        return loggerCache.computeIfAbsent(name, k -> new CadetLogger(name));
    }

    /**
     * Reports an error: one line on the console, and the full record in the log file.
     *
     * <p>No SLF4J call is made. SimpleLogger has no file appender here, so its only effect would be
     * a second console line in a different format ({@code [ERROR] Grep - msg}), printed
     * immediately before this method prints its own. The file copy below is this logger's
     * own, and the console copy goes through the shared formatter so it is themed and classified
     * like every other error the user sees.</p>
     *
     * @param message the error message
     */
    public void error(String message) {
        // Errors belong in the log file too; without this the rotating log would
        // contain every level except the one worth diagnosing a failure with.
        logToFile("ERROR", message);
        LoggingConfiguration.console().error(message);
    }

    /**
     * Reports an error and the exception behind it: one line on the console naming the exception
     * type, and the message with the whole stack trace in the log file.
     *
     * <p>The stack trace goes to the log file, and ONLY to the log file. Dumping it to the console
     * turned a mistyped flag into forty lines of Java frames above the one line that actually said
     * what was wrong. The exception type stays on the console line, because that is the part of a
     * trace a user can act on.</p>
     *
     * @param message   the error message
     * @param throwable the cause; {@code null} reports the message alone, as {@link #error(String)}
     */
    public void error(String message, Throwable throwable) {
        if (throwable == null) {
            error(message);
            return;
        }
        logToFile("ERROR", message + ": " + throwable.getMessage() +
                           System.lineSeparator() + stackTraceToString(throwable));
        LoggingConfiguration.console().error(
                message + ": " + throwable.getMessage()
                + " (" + throwable.getClass().getSimpleName() + ")");
    }

    /**
     * Renders a throwable's stack trace as a string.
     *
     * @param throwable the throwable to render; must not be null
     * @return the stack trace exactly as {@link Throwable#printStackTrace()} would print it
     */
    private static String stackTraceToString(Throwable throwable) {
        StringWriter stringWriter = new StringWriter();
        throwable.printStackTrace(new PrintWriter(stringWriter));
        return stringWriter.toString();
    }

    /**
     * Reports a warning: one line on the console, and the record in the log file.
     *
     * <p>The SLF4J call is gone for the same reason it is gone from {@link #error(String)}: with no
     * file appender configured, its only effect was a second console line in a different shape
     * ({@code [WARN] ConnectorAIClient - msg}, naming the Java class) beside the one the shared
     * formatter renders. Callers that want the log entry alone use {@link #warnToFile}.</p>
     *
     * @param message the warning
     */
    public void warn(String message) {
        logToFile("WARN", message);
        LoggingConfiguration.console().warning(message);
    }

    /**
     * Logs an error to the rotating log file only, without any console output.
     * <p>
     * Intended for callers that have already rendered the user-facing line themselves
     * (e.g. {@code ThemedOutputFormatter}). Those callers must not use {@link #error(String)},
     * which would print the same text a second time.
     *
     * @param message the error
     */
    public void errorToFile(String message) {
        logToFile("ERROR", message);
    }

    /**
     * Logs an error and the exception behind it, with its stack trace, to the rotating log file
     * only, for a caller whose failure goes on to be reported by whoever handles it.
     *
     * @param message   the error
     * @param throwable the cause, never {@code null}
     * @see #errorToFile(String)
     */
    public void errorToFile(String message, Throwable throwable) {
        logToFile("ERROR", message + ": " + throwable.getMessage()
                           + System.lineSeparator() + stackTraceToString(throwable));
    }

    /**
     * Logs a warning to the rotating log file only, without any console output.
     *
     * @param message the warning
     * @see #errorToFile(String)
     */
    public void warnToFile(String message) {
        logToFile("WARN", message);
    }

    /**
     * Logs an informational message to the rotating log file only, without any console output.
     *
     * @param message the message
     * @see #errorToFile(String)
     */
    public void infoToFile(String message) {
        logToFile("INFO", message);
    }

    /**
     * Records one line, masked, in the rotating log file.
     *
     * <p>Masked HERE, at the one point every one of this class's entry points reaches, rather than
     * beside each of them. {@code ThemedOutputFormatter} copies every error, warning and success
     * line the user is shown into this file, and {@code ObservabilityLogger} copies every failure
     * into it beside the debug log -- so it receives the same text the debug and session logs were
     * taught to mask, and {@code logging.logFile} is set by default, so it receives it on every
     * run.</p>
     *
     * @param level   the severity to record the line under
     * @param message the line, as the caller composed it
     */
    private void logToFile(String level, String message) {
        String recorded = SecretRedactor.redact(message);
        LogFileWriter.Acceptance acceptance = LogFileWriter.getInstance()
                .enqueue(new LogEntry(LocalDateTime.now(), level, logger.getName(), recorded));
        if (acceptance == LogFileWriter.Acceptance.QUEUE_FULL) {
            // This line will not reach the log file that the configuration asked for, so say so
            // rather than lose it silently. Only a full queue is a loss: when no log file is
            // configured there is nothing to lose, and echoing here would print a second copy of
            // every message the program logs -- beside the one its caller already rendered.
            StandardError.printLine("[LOG QUEUE FULL] " + level + ": " + recorded);
        }
    }

    /**
     * Records an informational message in the log file.
     *
     * <p>File only. An SLF4J call has no file appender behind it, so its sole effect would be to
     * print {@code [INFO] OpenAIBackend - Sending request to ...} on the console -- on every
     * request, in the retired bracketed vocabulary, naming the Java class. Everything
     * here is diagnostic; information meant for the user goes through
     * {@code OutputFormatter.printInfo}, which is themed, classified and verbosity-gated.</p>
     *
     * @param message the message
     */
    public void info(String message) {
        logToFile("INFO", message);
    }

    /**
     * Records a diagnostic message in the log file, and on the console when debugging, console
     * logging and verbose output are all switched on.
     *
     * <p>Every copy is masked like the file copy, the SLF4J one included: one message rendered
     * several times must not be safe in one rendering and not another.</p>
     *
     * @param message the message
     */
    public void debug(String message) {
        String recorded = SecretRedactor.redact(message);
        logger.debug(recorded);
        logToFile("DEBUG", message);
        if (echoesDebugToConsole()) {
            StandardError.printLine("[DEBUG] " + logger.getName() + " - " + recorded);
        }
    }

    /**
     * @return whether the configuration asks for debug lines on the console; no while it has not
     *         been read
     */
    private static boolean echoesDebugToConsole() {
        return LoggingConfiguration.current()
                                   .map(CadetLogger::asksForDebugOnConsole)
                                   .orElse(false);
    }

    private static boolean asksForDebugOnConsole(Configuration config) {
        return LoggingConfiguration.echoesToConsole(config) && LoggingConfiguration.asksForDebug(config);
    }

    /**
     * Records a trace-level message in the log file, masked in every copy as {@link #debug} is.
     *
     * @param message the message
     */
    public void trace(String message) {
        logger.trace(SecretRedactor.redact(message));
        logToFile("TRACE", message);
    }

    /** @return whether the underlying SLF4J logger has debug output enabled */
    public boolean isDebugEnabled() {
        return logger.isDebugEnabled();
    }

    /** @return whether the underlying SLF4J logger has trace output enabled */
    public boolean isTraceEnabled() {
        return logger.isTraceEnabled();
    }
}
