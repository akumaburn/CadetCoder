package com.eonmux.cadetcoder.logging;

import com.eonmux.cadetcoder.logging.LogConsole.Mark;
import com.eonmux.cadetcoder.util.Ticker;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Enhanced observability logger that provides detailed logging for command execution,
 * AI interactions, file operations, and system events with TUI-friendly formatting.
 *
 * <p>Every event goes to the debug log; with {@code --verbose} it is also traced on the console
 * through {@link VerboseTrace}.</p>
 *
 * <p>Thread-safe: instances are cached per component in a concurrent map and hold no mutable
 * state.</p>
 */
public final class ObservabilityLogger {
    private static final Map<String, ObservabilityLogger> loggers = new ConcurrentHashMap<>();

    /** What a request is logged as having been made at when it named no temperature. */
    private static final double DEFAULT_TEMPERATURE = 0.7;

    /** The parameter a request states its temperature under. */
    private static final String TEMPERATURE_PARAMETER = "temperature";

    /** How much of a command's arguments the trace shows. */
    private static final int SHOWN_ARGUMENT_CHARS = 100;

    /** How much of a prompt or a response the trace shows. */
    private static final int SHOWN_EXCHANGE_CHARS = 80;

    /** How long an operation takes before the trace shows it. */
    private static final long SLOW_OPERATION_MS = 1000;

    private final String componentName;
    private final DebugLogger debugLogger;
    private final CadetLogger cadetLogger;

    private ObservabilityLogger(String componentName) {
        this.componentName = componentName;
        this.debugLogger = DebugLogger.getInstance();
        this.cadetLogger = CadetLogger.getLogger("Observability." + componentName);
    }

    /**
     * Get or create an observability logger for a specific component.
     *
     * @param componentName the component's name, which every line it logs carries
     * @return the logger, shared by every caller naming the same component
     */
    public static ObservabilityLogger forComponent(String componentName) {
        return loggers.computeIfAbsent(componentName, ObservabilityLogger::new);
    }

    /**
     * Get observability logger for a command class.
     *
     * @param commandClass the command's class; its simple name less {@code Command} names the
     *                     component
     * @return the logger
     */
    public static ObservabilityLogger forCommand(Class<?> commandClass) {
        String componentName = commandClass.getSimpleName().replace("Command", "");
        return forComponent(componentName);
    }

    /**
     * Log the start of a command execution with parameters.
     *
     * @param commandName the command
     * @param args        its arguments; may be {@code null}
     * @param context     what the command has recorded about its run so far; may be {@code null}
     */
    public void commandStart(String commandName, String[] args, Map<String, Object> context) {
        String argsStr = args != null && args.length > 0 ? String.join(" ", args) : "<no args>";
        if (argsStr.length() > SHOWN_ARGUMENT_CHARS) {
            argsStr = argsStr.substring(0, SHOWN_ARGUMENT_CHARS - 3) + "...";
        }

        debugLogger.info(componentName, "COMMAND_START: " + commandName + " with args: " + argsStr);
        if (VerboseTrace.isOn()) {
            VerboseTrace.line(VerboseTrace.stamped(commandName + " " + argsStr), Mark.NONE);
        }
        if (context != null && !context.isEmpty()) {
            debugLogger.debug(componentName, "Command context: " + context);
        }
    }

    /**
     * Log command completion with result.
     *
     * @param commandName the command
     * @param exitCode    what it returned
     * @param durationMs  how long it took
     */
    public void commandComplete(String commandName, int exitCode, long durationMs) {
        String statusText = exitCode == 0 ? "SUCCESS" : "FAILED";
        debugLogger.info(componentName,
            String.format("COMMAND_COMPLETE: %s - %s (exit: %d, duration: %dms)",
                commandName, statusText, exitCode, durationMs));

        if (VerboseTrace.isOn()) {
            VerboseTrace.line(VerboseTrace.stamped(String.format("%s (%dms)", commandName, durationMs)),
                              exitCode == 0 ? Mark.SUCCESS : Mark.ERROR);
        }
    }

    /**
     * Log a command step or operation.
     *
     * @param step    what is being done
     * @param details more about it; may be {@code null}
     */
    public void commandStep(String step, String details) {
        debugLogger.debug(componentName, "STEP: " + step + " - " + details);
        if (VerboseTrace.isOn()) {
            VerboseTrace.line(VerboseTrace.stamped(step), Mark.NONE);
            VerboseTrace.detailIfAny(details);
        }
    }

    /**
     * Log AI interaction start.
     *
     * @param model      the model asked
     * @param prompt     the prompt
     * @param parameters the request parameters; may be {@code null}
     */
    public void aiRequestStart(String model, String prompt, Map<String, Object> parameters) {
        double temperature = temperatureOf(parameters);
        debugLogger.logAIRequest(prompt, model, temperature);

        if (VerboseTrace.isOn()) {
            VerboseTrace.line(VerboseTrace.stamped(
                    String.format("AI request to %s (temp: %s)", model, temperature)), Mark.NONE);
            VerboseTrace.detail("Prompt: " + VerboseTrace.truncated(prompt, SHOWN_EXCHANGE_CHARS));
        }
    }

    /**
     * The temperature a request was made at, as a number.
     *
     * <h2>Why a value this cannot read is not a failure</h2>
     *
     * <p>The map is whatever the caller assembled, so its {@code temperature} can be a
     * {@link Number}, the text of one, or absent -- and it can be present with a {@code null}
     * value, which {@link Map#getOrDefault} hands back rather than substituting the default for.
     * Reading it with {@code toString()} and {@code Double.parseDouble} therefore threw a
     * {@link NullPointerException} or a {@link NumberFormatException} straight out of
     * {@code aiRequestStart}, which killed the AI request this method was only there to describe.
     * A logger must never be the reason the work it is observing does not happen.</p>
     *
     * <p>A value that cannot be read is reported as the default rather than guessed at: the number
     * is a note in a log, and the request carries its own temperature to the provider whatever this
     * says about it.</p>
     *
     * @param parameters the request parameters, possibly {@code null}
     * @return the temperature to record
     */
    private static double temperatureOf(Map<String, Object> parameters) {
        Object stated = parameters == null ? null : parameters.get(TEMPERATURE_PARAMETER);
        if (stated instanceof Number number) {
            return number.doubleValue();
        }
        if (stated != null) {
            try {
                return Double.parseDouble(stated.toString().trim());
            } catch (NumberFormatException notANumber) {
                return DEFAULT_TEMPERATURE;
            }
        }
        return DEFAULT_TEMPERATURE;
    }

    /**
     * Log AI interaction completion. Backends do their own detailed debug logging; this records
     * the response's arrival.
     *
     * @param model      the model asked
     * @param response   the response; may be {@code null}
     * @param durationMs how long it took
     */
    public void aiRequestComplete(String model, String response, long durationMs) {
        debugLogger.debug(componentName, "AI_RESPONSE: " + model + " responded in " + durationMs + "ms, length=" +
                         (response != null ? response.length() : 0) + " chars");

        if (VerboseTrace.isOn()) {
            VerboseTrace.line(VerboseTrace.stamped(
                    String.format("AI response from %s (%dms)", model, durationMs)), Mark.SUCCESS);
            VerboseTrace.detail("Response: " + VerboseTrace.truncated(response, SHOWN_EXCHANGE_CHARS));
        }
    }

    /**
     * Log file operation.
     *
     * @param operation what was done
     * @param filePath  the file
     * @param outcome   whether it worked
     * @param details   more about it; may be {@code null}
     */
    public void fileOperation(String operation, String filePath, OperationOutcome outcome,
                              String details) {
        if (outcome == OperationOutcome.SUCCEEDED) {
            debugLogger.logFileOperationSucceeded(operation, filePath);
        } else {
            debugLogger.logFileOperationFailed(operation, filePath);
        }

        if (VerboseTrace.isOn()) {
            VerboseTrace.line(VerboseTrace.stamped(operation + " " + VerboseTrace.shortPath(filePath)),
                              markOf(outcome));
            VerboseTrace.detailIfAny(details);
        }
    }

    /**
     * Log network/protocol operation.
     *
     * @param call       the protocol, where the request went and what it asked
     * @param outcome    whether it worked
     * @param durationMs how long it took
     */
    public void protocolOperation(ProtocolCall call, OperationOutcome outcome, long durationMs) {
        debugLogger.debug(componentName,
            String.format("PROTOCOL: %s %s to %s - %s (%dms)",
                call.protocol(), call.operation(), call.endpoint(), outcome.label(), durationMs));

        if (VerboseTrace.isOn()) {
            VerboseTrace.line(VerboseTrace.stamped(String.format("%s %s %s (%dms)", call.protocol(),
                                                                 call.operation(), call.endpoint(),
                                                                 durationMs)),
                              markOf(outcome));
        }
    }

    private static Mark markOf(OperationOutcome outcome) {
        return outcome == OperationOutcome.SUCCEEDED ? Mark.SUCCESS : Mark.ERROR;
    }

    /**
     * Log security event.
     *
     * <p>Only a refusal is printed outside verbose mode. A request sent for review is printed when
     * its review decides.</p>
     *
     * @param event   what was checked
     * @param details what it was checked about; may be {@code null}
     * @param outcome what the check decided
     */
    public void securityEvent(String event, String details, SecurityOutcome outcome) {
        debugLogger.logSecurityEvent(event, details, outcome);

        boolean refused = outcome == SecurityOutcome.BLOCKED;
        if (refused || VerboseTrace.isOn()) {
            VerboseTrace.line(VerboseTrace.stamped("Security: " + event + " - " + outcome.label()),
                              refused ? Mark.WARNING : Mark.NONE);
            VerboseTrace.detailIfAny(details);
        }
    }

    /**
     * Log performance metric. Only a slow operation is traced on the console.
     *
     * @param operation  what was timed
     * @param durationMs how long it took
     * @param metrics    what else was measured; may be {@code null}
     */
    public void performance(String operation, long durationMs, Map<String, Object> metrics) {
        StringBuilder details = new StringBuilder();
        if (metrics != null) {
            metrics.forEach((key, value) -> {
                if (details.length() > 0) {
                    details.append(", ");
                }
                details.append(key).append(": ").append(value);
            });
        }

        debugLogger.logPerformance(operation, durationMs, details.toString());

        if (durationMs > SLOW_OPERATION_MS && VerboseTrace.isOn()) {
            VerboseTrace.line(VerboseTrace.stamped(String.format("%s (%dms)", operation, durationMs)),
                              Mark.WARNING);
            VerboseTrace.detailIfAny(details.toString());
        }
    }

    /**
     * Log an error with context.
     *
     * <p>The console copy is the shared formatter's, and only that one. A rendering of its own
     * here -- {@code ❌ [17:23:21.999] ✗ Error in execute: ...} -- on top of CadetLogger's
     * {@code ✗ ...} would report a single bad command-line flag more than once, in different
     * formats. The timestamp and the component name belong in the log file, which receives both.</p>
     *
     * <p>The operation name is for the LOG. Prefixed onto the console line, it would tell the user
     * "analyze_request: Error analyzing request: ..." -- naming an internal step they cannot act
     * on, in front of the sentence that actually says what broke.</p>
     *
     * @param operation the internal operation name, for the log
     * @param message   what went wrong
     * @param exception the cause, or {@code null}
     */
    public void error(String operation, String message, Exception exception) {
        errorQuietly(operation, message, exception);
        if (exception == null) {
            LoggingConfiguration.console().error(message);
        } else {
            LoggingConfiguration.console().error(
                    message + ": " + exception.getMessage()
                    + " (" + exception.getClass().getSimpleName() + ")");
        }
    }

    /**
     * Records an error without printing anything.
     *
     * <p>For a failure the command reports in its own words. A mistyped command-line flag, for
     * instance, is best answered with picocli's own sentence and the usage text; routing it through
     * {@link #error} as well produced a second, developer-shaped line above it naming the internal
     * operation and the Java exception class.</p>
     *
     * @param operation the internal operation name, for the log
     * @param message   what went wrong, for the log
     * @param exception the cause, or {@code null}
     */
    public void errorQuietly(String operation, String message, Exception exception) {
        debugLogger.error(componentName, operation + " failed: " + message, exception);
        cadetLogger.errorToFile(operation + ": " + message
                                + (exception == null ? "" : ": " + exception));
    }

    /**
     * Log a warning.
     *
     * @param operation what was being done
     * @param message   what is wrong
     */
    public void warning(String operation, String message) {
        debugLogger.warn(componentName, operation + ": " + message);
        if (VerboseTrace.isOn()) {
            VerboseTrace.line(VerboseTrace.stamped(operation + ": " + message), Mark.WARNING);
        }
    }

    /**
     * Log debug information, to the debug log only.
     *
     * @param operation what was being done
     * @param message   what to say
     */
    public void debug(String operation, String message) {
        debugLogger.debug(componentName, operation + ": " + message);
    }

    /**
     * Log user interaction.
     *
     * @param interaction what the user did
     * @param details     more about it; may be {@code null}
     */
    public void userInteraction(String interaction, String details) {
        debugLogger.debug(componentName, "USER_INTERACTION: " + interaction + " - " + details);
        if (VerboseTrace.isOn()) {
            VerboseTrace.line(VerboseTrace.stamped(interaction), Mark.NONE);
            VerboseTrace.detailIfAny(details);
        }
    }

    /**
     * Log data processing operation.
     *
     * <p>No literal " items": every caller already passes a plural noun phrase for
     * {@code dataType} ("excluded directories", "files with matches"), so the suffix produced lines
     * like "0 directories skipped items".</p>
     *
     * @param operation  what was done
     * @param dataType   what was processed, as a plural noun phrase
     * @param itemCount  how many
     * @param durationMs how long it took
     */
    public void dataProcessing(String operation, String dataType, int itemCount, long durationMs) {
        debugLogger.debug(componentName,
            String.format("DATA_PROCESSING: %s processed %d %s in %dms",
                operation, itemCount, dataType, durationMs));

        if (VerboseTrace.isOn()) {
            VerboseTrace.line(VerboseTrace.stamped(String.format("%s: %d %s (%dms)",
                                                                 operation, itemCount, dataType, durationMs)),
                              Mark.NONE);
        }
    }

    /**
     * Create a trace for the full lifecycle of an operation, timed on {@link System#nanoTime}.
     *
     * <p>The loggers are process-wide, so they read the process's own monotonic count rather than
     * a run's ticker: no change of the wall clock during the operation moves its duration.</p>
     *
     * @param operationName the operation
     * @return the trace, already started
     */
    public OperationTrace startTrace(String operationName) {
        return startTrace(operationName, System::nanoTime);
    }

    /**
     * Create a trace for the full lifecycle of an operation, timed on the ticker given.
     *
     * @param operationName the operation
     * @param ticker        what the operation's duration is measured on
     * @return the trace, already started
     */
    OperationTrace startTrace(String operationName, Ticker ticker) {
        return new OperationTrace(this, operationName, ticker);
    }

    /**
     * The full lifecycle of one operation: its start, its steps, and how it ended.
     *
     * <p>Thread-safe: its context is a concurrent map.</p>
     */
    public static final class OperationTrace {
        private final ObservabilityLogger logger;
        private final String operationName;
        /** What the operation's duration is measured on. */
        private final Ticker ticker;
        /** The ticker's reading when the operation started. */
        private final long startNanos;
        private final Map<String, Object> context;

        private OperationTrace(ObservabilityLogger logger, String operationName, Ticker ticker) {
            this.logger = logger;
            this.operationName = operationName;
            this.ticker = ticker;
            this.startNanos = ticker.nanos();
            this.context = new ConcurrentHashMap<>();

            logger.commandStep(operationName, "Started");
        }

        /**
         * Add context to the trace.
         *
         * @param key   what the value is
         * @param value the value
         * @return this trace
         */
        public OperationTrace withContext(String key, Object value) {
            context.put(key, value);
            return this;
        }

        /**
         * Log a step in the operation.
         *
         * @param stepName the step
         * @param details  more about it
         * @return this trace
         */
        public OperationTrace step(String stepName, String details) {
            logger.commandStep(operationName + " → " + stepName, details);
            return this;
        }

        /**
         * Complete the operation successfully.
         *
         * @param message what it achieved
         */
        public void success(String message) {
            long duration = ticker.since(startNanos).toMillis();
            logger.commandStep(operationName + " [OK]", message + " (" + duration + "ms)");
            logger.performance(operationName, duration, context);
        }

        /**
         * Complete the operation with failure.
         *
         * @param message   what went wrong
         * @param exception the cause; may be {@code null}
         */
        public void failure(String message, Exception exception) {
            long duration = ticker.since(startNanos).toMillis();
            logger.error(operationName, message + " (after " + duration + "ms)", exception);
        }
    }
}
