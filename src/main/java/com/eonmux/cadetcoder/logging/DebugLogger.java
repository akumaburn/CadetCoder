package com.eonmux.cadetcoder.logging;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.security.SecretRedactor;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The debug log: everything worth knowing when diagnosing a run, written only when the user asked
 * for debugging.
 *
 * <p>Lines are captured on the thread that logs them and written by one writer thread, into the
 * files {@link DebugLogFile} keeps bounded. With console logging and verbose output on, each line
 * is echoed to standard error as well.</p>
 *
 * <p>Thread-safe: any thread may log; {@link DebugLogWriter} alone writes the file.</p>
 */
public final class DebugLogger {

    private static DebugLogger instance;

    /** The running writer, or {@code null} while debug logging has not started. */
    private volatile DebugLogWriter writer;
    private volatile boolean        debugEnabled;

    private DebugLogger() {
        this.debugEnabled = LoggingConfiguration.current().map(LoggingConfiguration::asksForDebug)
                                                .orElse(false);
        if (debugEnabled) {
            initializeDebugLogging();
        }
    }

    /**
     * The one debug logger of this process, created on first use.
     *
     * @return the logger
     */
    public static synchronized DebugLogger getInstance() {
        if (instance == null) {
            instance = new DebugLogger();
        }
        return instance;
    }

    private void initializeDebugLogging() {
        Optional<Configuration> config = LoggingConfiguration.current();
        if (config.isEmpty()) {
            // Nowhere to write until the configuration has been read; a later call starts it.
            return;
        }
        try {
            writer = DebugLogWriter.start(DebugLogFile.startRun(config.get()));
        } catch (IOException e) {
            StandardError.printLine("Failed to initialize debug logging: " + e.getMessage());
            return;
        }
        com.eonmux.cadetcoder.util.ShutdownHooks.register("DebugLogger-Shutdown", this::shutdown);

        debug("DebugLogger", "Debug logging initialized. File: " + writer.path());
    }

    /**
     * Stops the writer once it has written what is queued, and closes the log.
     *
     * <p>Run by the shutdown hook; within the package, also by whatever retires this logger
     * before the process ends.</p>
     */
    void shutdown() {
        DebugLogWriter started = writer;
        if (started != null) {
            started.stop();
        }
    }

    /**
     * Queues one line, masked, and echoes it to the console when that is asked for.
     *
     * <p>Masked HERE, at the one point every writer passes through, rather than at each of them.
     * CommandRun masks a command's arguments before recording them, but a command may log those
     * same arguments through ObservabilityLogger into this file. A guarantee that depends on which
     * method a caller reached for is not a guarantee.</p>
     *
     * <p>A log whose file could not be opened has no writer, and its lines reach the console echo
     * alone, because a queue with no writer fills and then blocks every thread that logs.</p>
     */
    private void log(Level level, String source, String message, Throwable throwable) {
        if (!debugEnabled) {
            return;
        }
        DebugLogEntry  entry   = DebugLogEntry.capture(level, source, SecretRedactor.redact(message), throwable);
        DebugLogWriter started = writer;
        if (started != null) {
            try {
                started.put(entry);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        if (LoggingConfiguration.current().map(LoggingConfiguration::echoesToConsole).orElse(false)) {
            StandardError.printLine(entry.format());
            if (throwable != null) {
                StandardError.printTrace(entry.maskedTrace(), LoggingConfiguration.console());
            }
        }
    }

    private void traceAll(String source, List<String> lines) {
        lines.forEach(line -> trace(source, line));
    }

    private void debugAll(String source, List<String> lines) {
        lines.forEach(line -> debug(source, line));
    }

    /**
     * Logs a line at TRACE.
     *
     * @param source  the part of the tool it came from
     * @param message what to say
     */
    public void trace(String source, String message) {
        log(Level.TRACE, source, message, null);
    }

    /**
     * Logs a line at DEBUG.
     *
     * @param source  the part of the tool it came from
     * @param message what to say
     */
    public void debug(String source, String message) {
        log(Level.DEBUG, source, message, null);
    }

    /**
     * Logs a line at DEBUG with the exception it concerns.
     *
     * @param source    the part of the tool it came from
     * @param message   what to say
     * @param throwable the exception; may be {@code null}
     */
    public void debug(String source, String message, Throwable throwable) {
        log(Level.DEBUG, source, message, throwable);
    }

    /**
     * Logs a line at INFO.
     *
     * @param source  the part of the tool it came from
     * @param message what to say
     */
    public void info(String source, String message) {
        log(Level.INFO, source, message, null);
    }

    /**
     * Logs a line at WARN.
     *
     * @param source  the part of the tool it came from
     * @param message what to say
     */
    public void warn(String source, String message) {
        log(Level.WARN, source, message, null);
    }

    /**
     * Logs a line at WARN with the exception it concerns.
     *
     * @param source    the part of the tool it came from
     * @param message   what to say
     * @param throwable the exception; may be {@code null}
     */
    public void warn(String source, String message, Throwable throwable) {
        log(Level.WARN, source, message, throwable);
    }

    /**
     * Logs a line at ERROR.
     *
     * @param source  the part of the tool it came from
     * @param message what to say
     */
    public void error(String source, String message) {
        log(Level.ERROR, source, message, null);
    }

    /**
     * Logs a line at ERROR with the exception it concerns.
     *
     * @param source    the part of the tool it came from
     * @param message   what to say
     * @param throwable the exception; may be {@code null}
     */
    public void error(String source, String message, Throwable throwable) {
        log(Level.ERROR, source, message, throwable);
    }

    /**
     * Logs that a command was run, with its arguments.
     *
     * @param command the command's name
     * @param args    its arguments, already masked by the caller; may be {@code null}
     */
    public void logCommand(String command, String[] args) {
        if (!debugEnabled) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("COMMAND: ").append(command);
        if (args != null && args.length > 0) {
            sb.append(" ARGS: [");
            for (int i = 0; i < args.length; i++) {
                if (i > 0) {
                    sb.append(", ");
                }
                sb.append("'").append(args[i]).append("'");
            }
            sb.append("]");
        }
        debug("CommandExecution", sb.toString());
    }

    /**
     * Logs how a command ended.
     *
     * @param command  the command's name
     * @param exitCode what it returned
     * @param duration how long it took, in milliseconds
     */
    public void logResponse(String command, int exitCode, long duration) {
        if (!debugEnabled) {
            return;
        }
        String status = exitCode == 0 ? "SUCCESS" : "FAILED";
        debug("CommandExecution", String.format("RESPONSE: %s - %s (exit: %d, duration: %dms)",
                command, status, exitCode, duration));
    }

    /**
     * Logs a summary of a prompt sent to a model.
     *
     * @param prompt      the prompt; may be {@code null}
     * @param model       the model asked
     * @param temperature the temperature it was asked at
     */
    public void logAIRequest(String prompt, String model, double temperature) {
        if (!debugEnabled) {
            return;
        }
        debugAll("AI", ExchangeTraceLines.aiRequestSummary(prompt, model, temperature));
    }

    /**
     * Logs the whole of a request sent to a model, without truncation, at TRACE.
     *
     * @param prompt          the prompt; may be {@code null}
     * @param model           the model asked
     * @param temperature     the temperature it was asked at
     * @param fullRequestBody the request body as sent; may be {@code null}
     */
    public void logAIRequestTrace(String prompt, String model, double temperature, String fullRequestBody) {
        if (!debugEnabled) {
            return;
        }
        traceAll("AI-TRACE", ExchangeTraceLines.aiRequestTrace(prompt, model, temperature, fullRequestBody));
    }

    /**
     * Logs a summary of a model's response.
     *
     * @param response the response; may be {@code null}
     * @param duration how long it took, in milliseconds
     */
    public void logAIResponse(String response, long duration) {
        if (!debugEnabled) {
            return;
        }
        debugAll("AI", ExchangeTraceLines.aiResponseSummary(response, duration));
    }

    /**
     * Logs the whole of a model's response, without truncation, at TRACE.
     *
     * @param response         the parsed content; may be {@code null}
     * @param duration         how long it took, in milliseconds
     * @param fullResponseBody the response body as it arrived; may be {@code null}
     */
    public void logAIResponseTrace(String response, long duration, String fullResponseBody) {
        if (!debugEnabled) {
            return;
        }
        traceAll("AI-TRACE", ExchangeTraceLines.aiResponseTrace(response, duration, fullResponseBody));
    }

    /**
     * Logs an operation on a file that worked.
     *
     * @param operation what was done
     * @param path      the file
     */
    public void logFileOperationSucceeded(String operation, String path) {
        logFileOperation(operation, path, "SUCCESS");
    }

    /**
     * Logs an operation on a file that failed.
     *
     * @param operation what was attempted
     * @param path      the file
     */
    public void logFileOperationFailed(String operation, String path) {
        logFileOperation(operation, path, "FAILED");
    }

    private void logFileOperation(String operation, String path, String status) {
        if (!debugEnabled) {
            return;
        }
        debug("FileOperation", String.format("%s: %s - %s", operation, path, status));
    }

    /**
     * Logs a security decision, at WARN.
     *
     * @param event   what was checked
     * @param details what it was checked about
     * @param outcome what the check decided
     */
    public void logSecurityEvent(String event, String details, SecurityOutcome outcome) {
        if (!debugEnabled) {
            return;
        }
        warn("Security", String.format("%s - %s: %s", event, outcome.label(), details));
    }

    /**
     * Logs how long an operation took.
     *
     * @param operation what was timed
     * @param duration  how long it took, in milliseconds
     * @param details   more about it
     */
    public void logPerformance(String operation, long duration, String details) {
        if (!debugEnabled) {
            return;
        }
        debug("Performance", String.format("%s took %dms: %s", operation, duration, details));
    }

    /**
     * Logs an HTTP request at TRACE, with credential headers masked.
     *
     * @param method  the HTTP method
     * @param url     where it was sent
     * @param headers its headers; may be {@code null}
     * @param body    its body; may be {@code null}
     */
    public void logHTTPRequest(String method, String url, Map<String, String> headers, String body) {
        if (!debugEnabled) {
            return;
        }
        traceAll("HTTP-TRACE", ExchangeTraceLines.httpRequest(method, url, headers, body));
    }

    /**
     * Logs an HTTP response at TRACE, with credential headers masked.
     *
     * @param statusCode the HTTP status
     * @param body       its body; may be {@code null}
     * @param headers    its headers; may be {@code null}
     */
    public void logHTTPResponse(int statusCode, String body, Map<String, String> headers) {
        if (!debugEnabled) {
            return;
        }
        traceAll("HTTP-TRACE", ExchangeTraceLines.httpResponse(statusCode, body, headers));
    }

    /** @return whether debug logging is on */
    public boolean isDebugEnabled() {
        return debugEnabled;
    }

    /**
     * Switches debug logging on or off; switching it on starts the log if it has not started.
     *
     * @param enabled whether debug lines are recorded
     */
    public void setDebugEnabled(boolean enabled) {
        this.debugEnabled = enabled;
        if (enabled && writer == null) {
            initializeDebugLogging();
        }
    }

    /** The severities a debug line can carry. */
    public enum Level {
        TRACE, DEBUG, INFO, WARN, ERROR
    }
}
