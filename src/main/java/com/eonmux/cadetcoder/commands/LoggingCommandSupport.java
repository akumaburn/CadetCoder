package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.logging.ObservabilityLogger;
import com.eonmux.cadetcoder.logging.OperationOutcome;
import com.eonmux.cadetcoder.logging.ProtocolCall;
import com.eonmux.cadetcoder.logging.SecurityOutcome;
import com.eonmux.cadetcoder.logging.SessionLogger;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Base support class for commands that provides observability logging capabilities.
 * Commands can extend this class or use it as a mixin to get comprehensive logging.
 *
 * <h2>Where a run's state lives</h2>
 *
 * <p>The registry holds one instance of each command, and the same instance can be running on the
 * shell's command thread and on a worker's at once. So the name, start time and context of a run
 * are not fields of the instance: the run opened by {@link #startCommandLogging} is kept for the
 * thread it runs on until {@link #completeCommandLogging} closes it, and a run started on a thread
 * replaces one that thread left open. A run on one thread never logs another's name, duration or
 * context.</p>
 *
 * <p>The run is found through the thread rather than handed along as an object because nearly
 * every logging method here adds to it, and those methods are called from each subclass and from
 * the collaborators the commands hand themselves to as their logger: a run object passed
 * explicitly would have to appear in the signature of each of those calls. A run spans one
 * {@code execute} on one thread, which is the span a thread-local already describes. A
 * collaborator that logs from a thread of its own adds to a scratch context, never to another
 * run's.</p>
 *
 * <p>Thread-safe: the loggers it holds are, and the state of a run is confined to its thread.</p>
 */
public abstract class LoggingCommandSupport {
    private final ObservabilityLogger logger;
    private final SessionLogger sessionLogger;
    /** The run open on each thread; removed when it closes. */
    private final ThreadLocal<CommandRun> runs = new ThreadLocal<>();

    /**
     * One run of the command: what it is called, when it began, and the context it gathered.
     *
     * <p>When it began is a reading of {@link System#nanoTime}, which no change of the wall clock
     * moves, so the duration logged at its end is the time that passed. It is read directly rather
     * than from the run's {@code Ticker}, because it belongs to process-wide logging: the
     * loggers this support writes to read the same source, every command is built on this
     * support, and the duration is only ever logged. A command's own measurements are taken on the
     * ticker it is given, so under a test's ticker those and this duration differ.</p>
     *
     * <p>Not thread-safe; confined to the thread that opened it.</p>
     */
    private static final class CommandRun {
        private final String              name;
        private final long                startNanos = System.nanoTime();
        private final Map<String, Object> context    = new HashMap<>();

        CommandRun(String name) {
            this.name = name;
        }
    }

    protected LoggingCommandSupport() {
        this.logger = ObservabilityLogger.forCommand(this.getClass());
        this.sessionLogger = SessionLogger.getInstance();
    }
    
    /**
     * Start logging for command execution
     */
    protected void startCommandLogging(String commandName, String[] args) {
        CommandRun run = new CommandRun(commandName);
        runs.set(run);
        logger.commandStart(commandName, args, run.context);
    }
    
    /**
     * Complete command logging: closes this thread's run, and does nothing when this thread has
     * none open, so a completion without its start never logs a stale name.
     */
    protected void completeCommandLogging(int exitCode) {
        CommandRun run = runs.get();
        runs.remove();
        if (run != null) {
            logger.commandComplete(run.name, exitCode,
                                   TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - run.startNanos));
        }
    }

    /** @return the context of this thread's run, or a scratch map when none is open */
    private Map<String, Object> context() {
        CommandRun run = runs.get();
        return run == null ? new HashMap<>() : run.context;
    }
    
    /**
     * Log a step in command execution
     */
    protected void logStep(String step, String details) {
        logger.commandStep(step, details);
    }
    
    /**
     * Log an operation step with context
     */
    protected void logStep(String step) {
        logStep(step, null);
    }
    
    /**
     * Add context to the execution
     */
    protected void addContext(String key, Object value) {
        context().put(key, value);
    }
    
    /**
     * Log file operation
     */
    protected void logFileOperation(String operation, String filePath, OperationOutcome outcome,
                                    String details) {
        logger.fileOperation(operation, filePath, outcome, details);
        sessionLogger.logFileOperation(operation, filePath, outcome);
        addContext("lastFileOperation", operation + ":" + (filePath != null ? filePath : "<null>"));
    }
    
    /**
     * Log file operation without details
     */
    protected void logFileOperation(String operation, String filePath, OperationOutcome outcome) {
        logFileOperation(operation, filePath, outcome, null);
    }
    
    /**
     * Log AI interaction start
     */
    protected void logAIStart(String model, String prompt, Map<String, Object> parameters) {
        logger.aiRequestStart(model, prompt, parameters);
        addContext("aiModel", model);
        addContext("aiPromptLength", prompt != null ? prompt.length() : 0);
    }
    
    /**
     * Log AI interaction completion
     */
    protected void logAIComplete(String model, String response, long durationMs) {
        logger.aiRequestComplete(model, response, durationMs);
        addContext("aiResponseLength", response != null ? response.length() : 0);
        addContext("aiDuration", durationMs);
    }
    
    /**
     * Log user interaction
     */
    protected void logUserInteraction(String interaction, String details) {
        logger.userInteraction(interaction, details);
        addContext("lastUserInteraction", interaction);
    }
    
    /**
     * Log a security decision, which may also be a referral to review.
     */
    protected void logSecurityEvent(String event, String details,
                                    SecurityOutcome outcome) {
        logger.securityEvent(event, details, outcome);
        sessionLogger.logSecurityEvent(event, details, outcome);
        addContext("lastSecurityEvent", event + ":" + outcome.name());
    }
    
    /**
     * Log network/protocol operation
     */
    protected void logProtocolOperation(ProtocolCall call, OperationOutcome outcome, long durationMs) {
        logger.protocolOperation(call, outcome, durationMs);
        addContext("lastProtocolOp", call.protocol() + ":" + call.operation());
    }
    
    /**
     * Log performance metric
     */
    protected void logPerformance(String operation, long durationMs, Map<String, Object> metrics) {
        logger.performance(operation, durationMs, metrics);
        sessionLogger.logPerformance(operation, durationMs, metrics != null ? metrics.toString() : null);
    }
    
    /**
     * Log performance metric with simple context
     */
    protected void logPerformance(String operation, long durationMs) {
        logPerformance(operation, durationMs, context());
    }
    
    /**
     * Record an error in the logs AND print it to the console.
     *
     * <p>For a failure the command does not report in its own words. When the command prints its
     * own message -- which is the usual case, because a message aimed at whoever typed the command
     * is better than one aimed at whoever wrote it -- use {@link #logErrorQuietly}: using this
     * method as well is what makes one failure appear twice.</p>
     */
    protected void logError(String operation, String message, Exception exception) {
        logger.error(operation, message, exception);
        sessionLogger.logError(this.getClass().getSimpleName(), operation + ": " + message, exception);
        addContext("lastError", operation + ":" + message);
    }
    
    /**
     * Record an error in the logs without printing it.
     *
     * <p>For failures the command reports itself, in words aimed at the person who typed the
     * command rather than at whoever wrote it.</p>
     */
    protected void logErrorQuietly(String operation, String message, Exception exception) {
        logger.errorQuietly(operation, message, exception);
        sessionLogger.logError(this.getClass().getSimpleName(), operation + ": " + message, exception);
        addContext("lastError", operation + ":" + message);
    }

    /**
     * Record an error in the logs without printing it, for a failure with no exception behind it.
     *
     * @param operation the internal operation name, for the log
     * @param message   what went wrong, for the log
     */
    protected void logErrorQuietly(String operation, String message) {
        logErrorQuietly(operation, message, null);
    }

    /**
     * Log an error without an exception, and print it. See {@link #logError(String, String, Exception)}
     * for when to prefer the quiet variant.
     */
    protected void logError(String operation, String message) {
        logger.error(operation, message, (Exception) null);
        sessionLogger.logError(this.getClass().getSimpleName(), operation + ": " + message, null);
        addContext("lastError", operation + ":" + message);
    }
    
    /**
     * Log warning
     */
    protected void logWarning(String operation, String message) {
        logger.warning(operation, message);
        addContext("lastWarning", operation + ":" + message);
    }
    
    /**
     * Log debug information
     */
    protected void logDebug(String operation, String message) {
        logger.debug(operation, message);
    }
    
    /**
     * Log data processing operation
     */
    protected void logDataProcessing(String operation, String dataType, int itemCount, long durationMs) {
        logger.dataProcessing(operation, dataType, itemCount, durationMs);
        addContext("lastDataProcessing", operation + ":" + itemCount + " " + dataType);
    }
    
    /**
     * Start a complete operation trace
     */
    protected ObservabilityLogger.OperationTrace startTrace(String operationName) {
        return logger.startTrace(operationName);
    }
}