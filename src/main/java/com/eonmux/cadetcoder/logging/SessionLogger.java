package com.eonmux.cadetcoder.logging;

import com.eonmux.cadetcoder.config.Configuration;
import java.nio.file.InvalidPathException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Comprehensive session logger that captures all user interactions, commands,
 * and outputs for each session in a structured, readable format.
 * Session logs are stored in ~/.cadet/sessions/logs/.
 * <p>
 * The logs live in their own sub-directory so that they cannot be confused with the
 * session-state archives that {@code SessionStore} keeps
 * in ~/.cadet/sessions/: both are plain {@code .json} files with incompatible schemas, and in one
 * folder they break session restore. Logs written by earlier versions are migrated into the
 * sub-directory on start-up.
 * <p>
 * Thread-safe: any thread may log. Entries pass through a bounded queue to one writer thread, and
 * the files are written by that thread and, at shutdown, by the thread that stops it.
 */
public final class SessionLogger {
    private static final DateTimeFormatter FILE_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");

    /** Name of the sessions folder owned by SessionStore. */
    private static final String SESSIONS_DIR_NAME = "sessions";
    /** Sub-directory of {@link #SESSIONS_DIR_NAME} that holds this logger's output. */
    private static final String SESSION_LOGS_DIR_NAME = "logs";

    /**
     * The last line of a run that took no input and changed no conversation, such as
     * {@code cadet ls}. Pruning removes those runs' logs first: the limit counts runs, and
     * otherwise twenty such commands would delete the log of every conversation before them.
     */
    public static final String SESSION_ENDED_COMMANDS_ONLY = "Session ended (commands only)";

    /** How long the writer waits for the next entry before looking at whether it should stop. */
    private static final long WAIT_FOR_NEXT_MILLIS = 10L;
    /** How long shutdown gives the writer to finish what is already queued. */
    private static final long DRAIN_MILLIS = 5_000L;
    /** How many entries may wait to be written before further ones are lost. */
    private static final int PENDING_ENTRY_LIMIT = 5_000;
    /** How much of a prompt the readable line shows; the JSON copy keeps all of it. */
    private static final int SHOWN_PROMPT_CHARS = 500;
    /** How much of a request or response body the readable line shows. */
    private static final int SHOWN_BODY_CHARS = 200;

    private static SessionLogger instance;

    private final PendingEntries pending = new PendingEntries(PENDING_ENTRY_LIMIT);
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicLong entrySequence = new AtomicLong(0);

    /** Whether a person typed anything in this run. */
    private volatile boolean tookInput;

    private Thread loggerThread;
    private SessionLogFiles files;
    private String currentSessionId;
    /** When the session log started, as a date: epoch milliseconds, recorded in the log. */
    private long sessionStartTime;
    /**
     * When the session log started, as a reading of {@link System#nanoTime}: what the session's
     * total duration is measured from, so no change of the wall clock moves it.
     */
    private long sessionStartNanos;
    private volatile boolean sessionLoggingEnabled;

    private SessionLogger() {
        initializeSessionLogging();
    }

    /**
     * The one session logger of this process, started on first use.
     *
     * @return the logger
     */
    public static synchronized SessionLogger getInstance() {
        if (instance == null) {
            instance = new SessionLogger();
        }
        return instance;
    }

    private void initializeSessionLogging() {
        Optional<Configuration> config = LoggingConfiguration.current();
        if (config.isEmpty()) {
            sessionLoggingEnabled = false;
            return;
        }
        SessionLogSettings settings = SessionLogSettings.from(config.get().getLogging());
        this.sessionLoggingEnabled = settings.enabled();
        try {
            start(Paths.get(config.get().getBaseDir(), SESSIONS_DIR_NAME), settings);
        } catch (IOException | InvalidPathException e) {
            // Session logging is optional: a log that cannot be opened must not stop the program.
            reportUnstartable(e);
            sessionLoggingEnabled = false;
        }
    }

    private static void reportUnstartable(Exception cause) {
        StandardError.printLine("Failed to initialize session logging: " + cause.getMessage());
    }

    /**
     * Opens this session's log, keeps the directory bounded and starts the writer.
     *
     * @param sessionsDir the directory shared with the session-state archives
     * @param settings    what the configuration asks of the log
     * @throws IOException if the log directory or files cannot be created
     */
    private void start(Path sessionsDir, SessionLogSettings settings) throws IOException {
        Path sessionLogsDir = sessionsDir.resolve(SESSION_LOGS_DIR_NAME);

        // Move logs written by earlier versions out of the session-state directory so
        // they can neither shadow a session archive nor escape log retention. This runs
        // even when logging is disabled, because the stale files still need relocating.
        LegacySessionLogs.moveInto(sessionsDir, sessionLogsDir);

        if (!sessionLoggingEnabled) {
            return;
        }
        if (!Files.exists(sessionLogsDir)) {
            Files.createDirectories(sessionLogsDir);
        }
        startNewSessionLog(sessionLogsDir, settings);
        SessionLogRetention.prune(sessionLogsDir, settings.maxSessionLogs(), files.paths());
        startWriter();
        logSessionStart();
    }

    private void startNewSessionLog(Path sessionLogsDir, SessionLogSettings settings) throws IOException {
        currentSessionId = LoggingConfiguration.session().id().get();
        if (currentSessionId == null) {
            currentSessionId = "session-" + System.currentTimeMillis();
        }
        sessionStartTime  = System.currentTimeMillis();
        sessionStartNanos = System.nanoTime();
        String timestamp = LocalDateTime.now().format(FILE_DATE_FORMAT);
        files = SessionLogFiles.open(sessionLogsDir.resolve(currentSessionId + "_" + timestamp),
                                     new SessionLogFiles.SessionStart(currentSessionId, sessionStartTime),
                                     settings);
    }

    private void startWriter() {
        running.set(true);
        loggerThread = new Thread(this::runLoggerThread, "SessionLogger");
        loggerThread.setDaemon(true);
        loggerThread.start();
        com.eonmux.cadetcoder.util.ShutdownHooks.register("SessionLogger-Shutdown", this::shutdown);
    }

    private void runLoggerThread() {
        while (running.get() || !pending.isEmpty()) {
            try {
                SessionLogEntry entry = pending.next(WAIT_FOR_NEXT_MILLIS, TimeUnit.MILLISECONDS);
                recordWhatWasLost();
                if (entry != null) {
                    files.write(entry);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (RuntimeException e) {
                // The writer thread's own boundary: one entry that cannot be written must not end
                // the thread, or every entry after it would wait in the queue for nobody.
                StandardError.printLine("Error in session logger thread: " + e.getMessage());
            }
        }
    }

    /**
     * Ends the session and leaves the log complete.
     *
     * <p>The order matters: the closing record is queued, the writer is asked to stop, it is given
     * time to reach the end of the queue, and only then are the files closed. Anything the writer
     * did not reach is written here rather than dropped.</p>
     *
     * <p>This runs as a shutdown hook. A failure is told in one line, and the rest of the exit
     * goes on; escaping the hook would only print a stack trace in place of that line.</p>
     */
    public void shutdown() {
        if (!sessionLoggingEnabled) return;

        try {
            closeSession();
        } catch (RuntimeException e) {
            StandardError.printLine("Error during session logger shutdown: " + e.getMessage());
        }
    }

    private void closeSession() {
        logSessionEnd();

        running.set(false);
        awaitWriter();
        writeWhatIsLeft();
        files.close();
    }

    /**
     * Waits for the writer to reach the end of the queue.
     *
     * <h2>Why it is not interrupted first</h2>
     *
     * <p>The writer spends nearly all its life waiting for the next entry, so an interrupt almost
     * always landed in that wait, ended the loop through the {@link InterruptedException} and left
     * everything still queued unwritten -- at shutdown, the "Session ended" record that had been
     * queued one line earlier. It is asked to stop through the flag it checks each time round, and
     * interrupted only if it is still going long afterwards, which means it is stuck rather than
     * busy.</p>
     */
    private void awaitWriter() {
        if (loggerThread == null) {
            return;
        }
        try {
            loggerThread.join(DRAIN_MILLIS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        if (loggerThread.isAlive()) {
            StandardError.printLine("Warning: session logger did not finish within " + DRAIN_MILLIS
                                 + "ms; the " + pending.size() + " entries it had left are being "
                                 + "written by the thread that is shutting it down");
            loggerThread.interrupt();
        }
        loggerThread = null;
    }

    /** Writes whatever the writer did not reach, so the end of a session is not lost with it. */
    private void writeWhatIsLeft() {
        for (SessionLogEntry entry = pending.nextIfWaiting(); entry != null;
             entry = pending.nextIfWaiting()) {
            files.write(entry);
        }
        recordWhatWasLost();
    }

    /**
     * Records what a person typed.
     *
     * @param input the line as typed, already masked by the caller where it can carry a credential
     */
    public void logUserInput(String input) {
        if (!sessionLoggingEnabled) return;
        tookInput = true;
        log(SessionEvent.of(LogEntryType.USER_INPUT, "InteractiveShell", input, null));
    }

    /**
     * Records that a command started.
     *
     * @param command the command's name
     * @param args    its arguments; {@code null} or empty when it had none
     */
    public void logCommandStart(String command, String[] args) {
        if (!sessionLoggingEnabled) return;
        Map<String, String> metadata = new HashMap<>();
        if (args != null && args.length > 0) {
            metadata.put("args", String.join(" ", args));
            metadata.put("argCount", String.valueOf(args.length));
        }
        log(SessionEvent.of(LogEntryType.COMMAND_START, "CommandRegistry", command, metadata));
    }

    /**
     * Records what a command printed.
     *
     * <p>The console hands it over without the display markers that tell the shell which output
     * to collapse. They are instructions to one renderer, not part of what the command said, and a
     * log is read by people and by tools that know nothing about them.</p>
     *
     * @param said the text as it was printed, display markers removed
     */
    public void logCommandOutput(String said) {
        if (!sessionLoggingEnabled) return;
        Map<String, String> metadata = new HashMap<>();
        metadata.put("outputLength", String.valueOf(said != null ? said.length() : 0));
        log(SessionEvent.of(LogEntryType.COMMAND_OUTPUT, "CommandRegistry", said, metadata));
    }

    /**
     * Records that a command finished.
     *
     * @param command  the command's name
     * @param exitCode what it returned
     * @param duration how long it took, in milliseconds
     */
    public void logCommandEnd(String command, int exitCode, long duration) {
        if (!sessionLoggingEnabled) return;
        Map<String, String> metadata = new HashMap<>();
        metadata.put("exitCode", String.valueOf(exitCode));
        metadata.put("duration", String.valueOf(duration));
        metadata.put("success", String.valueOf(exitCode == 0));
        log(SessionEvent.of(LogEntryType.COMMAND_END, "CommandRegistry", command, metadata));
    }

    /**
     * Records a prompt sent to the model: shortened in the readable line, whole in the JSON copy.
     *
     * @param source the part of the tool that sent it
     * @param model  the model asked
     * @param prompt the prompt
     */
    public void logAIRequest(String source, String model, String prompt) {
        if (!sessionLoggingEnabled) return;
        Map<String, String> metadata = new HashMap<>();
        metadata.put("model", model);
        metadata.put("promptLength", String.valueOf(prompt != null ? prompt.length() : 0));
        metadata.put("prompt", prompt);
        log(SessionEvent.of(LogEntryType.AI_REQUEST, source,
                            "AI request sent: " + shortened(prompt, SHOWN_PROMPT_CHARS), metadata));
    }

    /**
     * Records a request sent to a model provider, with its whole payload, masked.
     *
     * @param source  the part of the tool that sent it
     * @param request the request as it was sent
     */
    public void logLLMRequest(String source, LoggedModelRequest request) {
        if (!sessionLoggingEnabled) return;
        log(SessionEvent.of(LogEntryType.LLM_REQUEST, source,
                            "LLM request to " + request.endpoint() + ": "
                            + shortened(request.redactedPayload(), SHOWN_BODY_CHARS),
                            request.metadata()));
    }

    /**
     * Records a model provider's response, with its whole body and headers, masked.
     *
     * @param source   the part of the tool that received it
     * @param response the response as it arrived
     */
    public void logLLMResponse(String source, LoggedModelResponse response) {
        if (!sessionLoggingEnabled) return;
        Map<String, String> metadata = response.metadata();
        log(SessionEvent.of(LogEntryType.LLM_RESPONSE, source,
                            "LLM response (HTTP " + response.statusCode() + "): "
                            + shortened(metadata.get("fullResponse"), SHOWN_BODY_CHARS),
                            metadata));
    }

    /** @return the text cut at {@code shown} characters and marked as cut, or as it was */
    private static String shortened(String text, int shown) {
        return text != null && text.length() > shown ? text.substring(0, shown) + "... [truncated]" : text;
    }

    /**
     * Records that a model's response arrived.
     *
     * @param source   the part of the tool that received it
     * @param response the response
     * @param duration how long it took, in milliseconds
     */
    public void logAIResponse(String source, String response, long duration) {
        if (!sessionLoggingEnabled) return;
        Map<String, String> metadata = new HashMap<>();
        metadata.put("responseLength", String.valueOf(response != null ? response.length() : 0));
        metadata.put("duration", String.valueOf(duration));
        log(SessionEvent.of(LogEntryType.AI_RESPONSE, source, "AI response received", metadata));
    }

    /**
     * Records an operation on a file.
     *
     * @param operation what was done
     * @param path      the file
     * @param outcome   whether it worked
     */
    public void logFileOperation(String operation, String path, OperationOutcome outcome) {
        if (!sessionLoggingEnabled) return;
        Map<String, String> metadata = new HashMap<>();
        metadata.put("path", path);
        metadata.put("success", String.valueOf(outcome == OperationOutcome.SUCCEEDED));
        log(SessionEvent.of(LogEntryType.FILE_OPERATION, "FileSystem", operation, metadata));
    }

    /**
     * Records an error.
     *
     * @param source    the part of the tool it came from
     * @param message   what went wrong
     * @param exception the cause; may be {@code null}
     */
    public void logError(String source, String message, Throwable exception) {
        if (!sessionLoggingEnabled) return;
        log(SessionEvent.failure(source, message, exception));
    }

    /**
     * Records something that happened to the session itself.
     *
     * @param event   what happened
     * @param details more about it
     */
    public void logSessionEvent(String event, String details) {
        if (!sessionLoggingEnabled) return;
        log(SessionEvent.of(LogEntryType.SESSION_EVENT, "SessionStore", event + ": " + details, null));
    }

    /**
     * Logs a security decision. A request sent for review has no {@code allowed} yet: its
     * {@code outcome} says so, and the review's answer is logged as an event of its own.
     *
     * @param event   what was checked
     * @param details what it was checked about
     * @param outcome what the check decided
     */
    public void logSecurityEvent(String event, String details, SecurityOutcome outcome) {
        if (!sessionLoggingEnabled) return;
        Map<String, String> metadata = new HashMap<>();
        if (outcome == SecurityOutcome.SENT_FOR_REVIEW) {
            metadata.put("outcome", "sent for review");
        } else {
            metadata.put("allowed", String.valueOf(outcome == SecurityOutcome.ALLOWED));
        }
        log(SessionEvent.of(LogEntryType.SECURITY_EVENT, "Security", event + ": " + details, metadata));
    }

    /**
     * Records how long an operation took.
     *
     * @param operation what was timed
     * @param duration  how long it took, in milliseconds
     * @param details   more about it; may be {@code null}
     */
    public void logPerformance(String operation, long duration, String details) {
        if (!sessionLoggingEnabled) return;
        Map<String, String> metadata = new HashMap<>();
        metadata.put("duration", String.valueOf(duration));
        if (details != null) {
            metadata.put("details", details);
        }
        log(SessionEvent.of(LogEntryType.PERFORMANCE, "Performance", operation, metadata));
    }

    private void logSessionStart() {
        Map<String, String> metadata = new HashMap<>();
        metadata.put("sessionId", currentSessionId);
        metadata.put("startTime", String.valueOf(sessionStartTime));
        log(SessionEvent.of(LogEntryType.SESSION_EVENT, "SessionLogger", "Session started", metadata));
    }

    private void logSessionEnd() {
        long endTime = System.currentTimeMillis();
        long duration = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - sessionStartNanos);

        Map<String, String> metadata = new HashMap<>();
        metadata.put("sessionId", currentSessionId);
        metadata.put("endTime", String.valueOf(endTime));
        metadata.put("totalDuration", String.valueOf(duration));
        metadata.put("totalEntries", String.valueOf(entrySequence.get()));
        boolean conversation = tookInput || sessionChanged();
        metadata.put("conversation", String.valueOf(conversation));

        log(SessionEvent.of(LogEntryType.SESSION_EVENT, "SessionLogger",
                            conversation ? "Session ended" : SESSION_ENDED_COMMANDS_ONLY, metadata));
    }

    /** @return whether this run changed the conversation, read without starting the session */
    private static boolean sessionChanged() {
        try {
            return LoggingConfiguration.session().changedSinceStart().getAsBoolean();
        } catch (IllegalArgumentException unreadable) {
            // The session could not be rendered to compare. Unknown counts as a conversation: the
            // log is then kept like one.
            return true;
        }
    }

    /**
     * Records an event, or counts it as lost if the writer is too far behind to take it.
     *
     * <p>What is masked, and where, is settled in {@link SessionLogEntry}. This logger is handed
     * every line a command prints and the file it writes is on by default, readable by anyone who
     * can read the home directory, so the rule holds for every caller rather than for the ones
     * somebody audited.</p>
     */
    private void log(SessionEvent event) {
        if (!sessionLoggingEnabled) return;

        pending.add(SessionLogEntry.of(entrySequence.incrementAndGet(), event));
    }

    /**
     * Writes down what the queue could not take, where it could not take it.
     *
     * <p>Done by the writer rather than by the thread that lost the entry: the writer is the only
     * one that touches the files, and the record is worth having only where the missing entries
     * would have been. It is written straight out rather than queued, because the queue being full
     * is the whole of what there is to say.</p>
     */
    private void recordWhatWasLost() {
        pending.whatWasLost().ifPresent(loss -> files.write(
                SessionLogEntry.of(entrySequence.incrementAndGet(),
                                   SessionEvent.failure("SessionLogger", loss, null))));
    }

    /** @return the id of the session this log belongs to, or {@code null} when none is kept */
    public String getCurrentSessionId() {
        return currentSessionId;
    }

    /** @return the readable log of this session, or {@code null} when none is kept */
    public Path getSessionLogFile() {
        return files == null ? null : files.readablePath();
    }

    /** @return the JSON copy of this session's log, or {@code null} when none is written */
    public Path getStructuredLogFile() {
        return files == null ? null : files.structuredPath();
    }

    /** @return whether this run keeps a session log */
    public boolean isSessionLoggingEnabled() {
        return sessionLoggingEnabled;
    }
}
