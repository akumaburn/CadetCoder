package com.eonmux.cadetcoder.session;

import com.eonmux.cadetcoder.ai.metrics.TokenEstimator;
import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.timers.TimerRegistry;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntSupplier;

/**
 * The session of a run: the conversation, the to-do list, the scrollback and the resume point,
 * kept in {@code session.json} under the base directory and archived beside it.
 *
 * <p>Built once per run by the composition root, the first time something needs the session, so a
 * run that never uses it does not read or write it.</p>
 *
 * <p>Thread-safe: command threads, workers and the shutdown hook all reach the one session, and
 * every read and write of it holds this store's monitor. Accessors hand out copies, because the
 * session is serialised whole under the same monitor.</p>
 */
public final class SessionStore {
    /**
     * Maximum number of archived session files kept in the session history directory.
     * The oldest sessions beyond this cap are pruned whenever a session is archived,
     * so the history directory cannot grow without bound. The currently active session
     * is never pruned.
     * <p>
     * There is no session section in {@link com.eonmux.cadetcoder.config.Configuration}
     * to host this value, so it is kept as a named constant here.
     */
    public static final int MAX_SESSION_HISTORY_FILES = 50;

    /** What marks the person's own turn in the conversation history. */
    private static final String USER_TURN = "User: ";

    private final  SessionDocuments       documents = new SessionDocuments();
    private final  String                 sessionFilePath;
    private final  SessionArchive         archive;
    /** How many tokens the configured model accepts, which bounds the stored conversation. */
    private final  IntSupplier            windowTokens;
    /** The session's timers: recorded in a resume point, and stopped when the session is left. */
    private final  TimerRegistry          timers;
    /**
     * The session's moments: when it began and was last saved, when a run in it was interrupted,
     * and when an unreadable session file was set aside.
     */
    private final  Clock                  clock;

    /** Set once a session is restored, so only a continued run reopens its conversation. */
    private volatile boolean resumed = false;

    /** How many outermost runs that may save a resume point were opened over this store. */
    private final AtomicLong resumableRunsOpened = new AtomicLong();

    /**
     * Where the current scrollback is fetched from when a session is saved.
     *
     * <p>Pulled rather than pushed. A session is written after every exchange, and copying the whole
     * scrollback into this object on each of those — most of which are never saved to disk before
     * the next one replaces them — would be work done over and over for one eventual read. The shell
     * registers a source; saving asks it for a bounded snapshot at the moment it is needed.</p>
     *
     * <p>Absent outside the interactive shell, where there is no scrollback to keep.</p>
     */
    private volatile java.util.function.Supplier<List<TranscriptEntry>> transcriptSource;
    private        SessionState   sessionState;

    /**
     * The session as {@code session.json} holds it, without its {@code lastModified} stamp, or
     * {@code null} when the file does not hold this session.
     *
     * <p>A save compares against it and writes nothing when nothing changed. A save that always
     * wrote would stamp a new {@code lastModified} each time, so a command that only read the
     * session would move it to the top of the archive's recency order.</p>
     */
    private JsonNode onDisk;

    /**
     * What to tell the user when the session started in place of another directory's is first
     * written, or {@code null}. See {@link #startInItsOwnDirectory()}.
     */
    private String notOnDiskYet;

    /** The session as this store found it; see {@link #changedSinceStart()}. */
    private final JsonNode atStart;

    /**
     * Opens the session kept under a base directory: the one {@code session.json} holds when it was
     * started in the working directory, or a new one.
     *
     * @param baseDir      the base directory the session and its archive live in
     * @param windowTokens how many tokens the configured model accepts, read when the stored
     *                     conversation is bounded, which bounds it
     * @param timers       the timers the session's runs set, recorded in a resume point and
     *                     stopped when the session is left for another
     * @param clock        the session's moments: when it began and was last saved, when a run in
     *                     it was interrupted, and when an unreadable session file was set aside
     */
    public SessionStore(Path baseDir, IntSupplier windowTokens, TimerRegistry timers, Clock clock) {
        Objects.requireNonNull(baseDir, "baseDir");
        this.windowTokens = Objects.requireNonNull(windowTokens, "windowTokens");
        this.timers       = Objects.requireNonNull(timers, "timers");
        this.clock        = Objects.requireNonNull(clock, "clock");
        sessionFilePath   = baseDir.resolve("session.json").toString();
        archive           = new SessionArchive(baseDir.resolve("sessions").toString(), documents,
                                               clock);
        loadSession();
        atStart           = contentOf(sessionState);
    }

    /**
     * The clock the session's moments are read from, which a run interrupted in it stamps its
     * resume point with.
     *
     * @return the clock
     */
    public Clock clock() {
        return clock;
    }

    /**
     * Whether the session differs from the one this store started with.
     *
     * <p>Answered from memory and not from what was saved, because it is asked on the way out of
     * the process, while the save on exit may still be running.</p>
     *
     * @return whether anything in the session changed, or another session was opened
     */
    public synchronized boolean changedSinceStart() {
        return sessionState != null && !contentOf(sessionState).equals(atStart);
    }

    /**
     * Loads the session from the session file. Initializes a default session if the file does not exist or fails to load.
     */
    private void loadSession() {
        File sessionFile = new File(sessionFilePath);
        File parentDir   = sessionFile.getParentFile();
        if (parentDir != null && !parentDir.exists()) {
            parentDir.mkdirs();
        }
        if (sessionFile.exists()) {
            sessionState = documents.read(sessionFile);
            if (sessionState == null) {
                OutputFormatter.printError("Failed to load session from " + sessionFilePath);
                preserveUnreadableSession(sessionFile);
                initializeDefaultSession();
            } else if (!sessionState.isHere()) {
                startInItsOwnDirectory();
            } else {
                onDisk = contentOf(sessionState);
                // Housekeeping, not news: this happens on every command, and a one-line `ls` should
                // not be bracketed by session bookkeeping the user never asked about. It stays in
                // the debug log, where it is useful when a session does go wrong.
                DebugLogger.getInstance().debug("SessionStore", "Session loaded from " + sessionFilePath);
            }
        } else {
            initializeDefaultSession();
        }
    }

    /**
     * Puts the session left by another directory back in the archive and opens a new one here.
     *
     * <h2>Why the load answers the directory at all</h2>
     *
     * <p>{@code session.json} is one file under {@code baseDir}, shared by every directory the tool
     * runs in. Left ungated, the first command in a second project would continue the first
     * project's conversation: its history would go into the prompt, its resume point would read as
     * if it were here, and the new work would pile up on turns about files this directory does not
     * have. A run the
     * user asked to carry on says so with {@code --continue} or {@code --resume}, and
     * {@link #loadSessionById(String)} opens what was named without asking where it came from. This
     * load answers only the implicit question — "continue the session that was here" — and a session
     * that was not here is not continued.</p>
     *
     * <p>The session being left is archived first, so nothing is lost: {@code --continue} and
     * {@code session resume <id>} still reach it, and the next run in its own directory continues it
     * from the archive exactly as before.</p>
     */
    private void startInItsOwnDirectory() {
        String left = sessionState.getProject();
        DebugLogger.getInstance().debug("SessionStore",
                "The session in " + sessionFilePath + " was started in " + left
                + "; starting a new one for " + ResumePoint.projectHere());
        // The archive already holds this session in the usual case, because every save archives
        // it. Writing it again would change nothing but its modification time, which is what
        // --continue orders by, so it is written only when the archive does not hold it as it is.
        // That keeps a session the archive never received reachable by --resume.
        if (!archive.holdsExactly(sessionState)) {
            archiveQuietly();
        }
        // The new session stays in memory until it holds something, and so does the notice. A
        // command that never used the session, such as an update check, would otherwise write an
        // empty session over session.json, and the next run back in the other directory would
        // start afresh instead of carrying on its conversation.
        initializeDefaultSession();
        notOnDiskYet = "The previous session was started in " + left
                       + "; starting a new session for this directory. Reopen the old one with "
                       + "--continue or " + CommandUsage.render("session resume <id>") + ".";
    }

    /**
     * Moves a session file that could not be read out of the way, under a name that says why.
     *
     * <p>Without this the recovery would be destructive: an unreadable file would be replaced by a
     * fresh session, and the very next save would write over it. A session file is unreadable for
     * reasons that
     * are often recoverable by hand — a partial write from a machine that lost power, a document
     * from a build with a different shape — and none of them is a reason to destroy the only copy
     * of a conversation. The failure is already reported; this makes it undoable.</p>
     *
     * @param sessionFile the file that would not parse
     */
    private void preserveUnreadableSession(File sessionFile) {
        Path source = sessionFile.toPath();
        Path kept   = source.resolveSibling(
                sessionFile.getName() + ".unreadable-" + clock.millis());
        try {
            java.nio.file.Files.move(source, kept);
            OutputFormatter.printInfo("Kept the unreadable session as " + kept.getFileName()
                                      + "; starting a new one.");
        } catch (IOException | SecurityException e) {
            // Nothing further to try: the new session will replace it, and the parse failure has
            // already been reported.
            DebugLogger.getInstance().debug("SessionStore",
                    "Could not set aside the unreadable session file: " + e.getMessage());
        }
    }

    /**
     * Initializes a default session state.
     */
    private void initializeDefaultSession() {
        String sessionId = archive.newSessionId();
        onDisk       = null;
        notOnDiskYet = null;
        sessionState = new SessionState();
        sessionState.setSessionId(sessionId);
        long now     = clock.millis();
        sessionState.setCreatedAt(now);
        sessionState.setLastModified(now);
        sessionState.setConversationHistory(new ArrayList<>());
        sessionState.setTodoList(new ArrayList<>());
        sessionState.setTranscript(new ArrayList<>());
        // The stamp is what a later run in another directory reads to leave this session alone. It
        // is set here and never refreshed: a session belongs to the directory it was started in.
        sessionState.setProject(ResumePoint.projectHere());
    }

    /**
     * Saves the current session state.
     */
    public void saveState() {
        saveSession();
    }

    /**
     * Registers where to read the scrollback from when saving.
     *
     * @param source supplies the regions to persist; {@code null} stops the transcript being saved
     */
    public void setTranscriptSource(java.util.function.Supplier<List<TranscriptEntry>> source) {
        this.transcriptSource = source;
    }

    /**
     * The scrollback restored with this session.
     *
     * <p>A copy, for the reason {@link #getConversationHistory()} gives: the session's own list is
     * written from command threads under this monitor and read by callers that are not holding it,
     * so handing out the live one let a reader walk it while a save was replacing it.</p>
     *
     * @return the saved regions, empty when the session had none
     */
    public synchronized List<TranscriptEntry> getTranscript() {
        return sessionState == null ? List.of() : new ArrayList<>(sessionState.getTranscript());
    }

    /**
     * Saves the session, with the shell's scrollback and the standing timers as they are now.
     */
    public synchronized void saveSession() {
        if (sessionState == null) {
            return;
        }
        captureTranscript();
        captureTimers();
        persist();
    }

    /**
     * Records the session's timers in the resume point, as they stand now.
     *
     * <p>The point is saved when the run is interrupted, and the timers can change after that: the
     * user can cancel one, and one can fire its last time. The point has to describe the timers as
     * they are when the process exits, because those are the ones a resume in a new process sets
     * again. A point from another process is left alone: this process holds none of its timers, and
     * reading them here would empty it.</p>
     */
    private void captureTimers() {
        ResumePoint point = sessionState.getResumePoint();
        if (point == null || !point.timersAreSet()) {
            return;
        }
        sessionState.setResumePoint(point.withTimers(ResumePoint.Timer.inSession(timers)));
    }

    /**
     * Where the last interrupted run stopped.
     *
     * @return the resume point, or empty when there is nothing to resume
     */
    public synchronized java.util.Optional<ResumePoint> getResumePoint() {
        return java.util.Optional.ofNullable(sessionState.getResumePoint());
    }

    /**
     * Keeps where an interrupted run stopped, in place of any earlier one, and saves the session.
     *
     * <p>Saved at once rather than at the next exchange. The point is for a run the user stopped,
     * and the next thing the user does may be to close the terminal.</p>
     *
     * @param point where the run stopped
     */
    public synchronized void setResumePoint(ResumePoint point) {
        sessionState.setResumePoint(point);
        saveSession();
    }

    /**
     * Counts one more outermost run that may save a resume point here.
     *
     * <p>Kept by the store, so only runs over this store can make one of its saves late; see
     * {@code ResumeScope}.</p>
     *
     * @return the run's place in the count
     */
    public long openResumableRun() {
        return resumableRunsOpened.incrementAndGet();
    }

    /** @return how many outermost runs that may save a resume point were opened over this store */
    public long resumableRunsOpened() {
        return resumableRunsOpened.get();
    }

    /** Forgets the resume point, and saves the session. */
    public synchronized void clearResumePoint() {
        if (sessionState.getResumePoint() == null) {
            return;
        }
        sessionState.setResumePoint(null);
        saveSession();
    }

    /**
     * Takes a copy of the shell's scrollback, if there is a shell to take it from.
     *
     * <p>The scrollback is a convenience: a source that fails to give it is logged, the copy saved
     * before is kept, and the conversation, the todo list and everything else the file carries are
     * saved all the same.</p>
     */
    private void captureTranscript() {
        java.util.function.Supplier<List<TranscriptEntry>> source = transcriptSource;
        if (source == null) {
            return;
        }
        try {
            sessionState.setTranscript(source.get());
        } catch (RuntimeException e) {
            DebugLogger.getInstance().warn("SessionStore", "The scrollback was not saved", e);
        }
    }

    /**
     * Writes the session as it currently stands.
     *
     * <p>Separate from {@link #saveSession()} because switching sessions must NOT take the screen
     * on the way past: the scrollback on display belongs to the session being left, and pulling it
     * while the incoming one is in place would write the old session's screen into the new
     * session's file — losing exactly the thing the incoming session was opened to show.</p>
     */
    private void persist() {
        persist(WhenEmpty.LEAVE_UNWRITTEN);
    }

    /**
     * What a save does with a new session that holds nothing.
     *
     * <p>It is written when the user switched to it, because {@code session.json} has to name it;
     * it is not when the session only started because the run began here.</p>
     */
    private enum WhenEmpty { WRITE, LEAVE_UNWRITTEN }

    /**
     * Writes the session when it differs from what {@code session.json} holds.
     *
     * @param whenEmpty what to do with a new session that holds nothing
     */
    private void persist(WhenEmpty whenEmpty) {
        JsonNode content = contentOf(sessionState);
        if (content.equals(onDisk)
            || (onDisk == null && whenEmpty == WhenEmpty.LEAVE_UNWRITTEN && sessionState.holdsNothing())) {
            return;
        }
        // Stamped BEFORE the current session is written rather than inside the archiving step that
        // follows it, so session.json is never one save behind its own archive.
        sessionState.setLastModified(clock.millis());
        writeCurrentSession(content);
        // Keep the session history in step with the current session so that
        // --continue / --resume have an up-to-date archive to restore from. A session that holds
        // nothing is archived only when the user switched to it, so that the session listing shows
        // it. One that started because a run began here has nothing to restore: it would count
        // against MAX_SESSION_HISTORY_FILES, and as the newest file be what --continue opened.
        if (whenEmpty == WhenEmpty.WRITE || !sessionState.holdsNothing()) {
            archiveQuietly();
        }
    }

    /** Writes {@code session.json}, and gives the notice that was waiting for the first write. */
    private void writeCurrentSession(JsonNode content) {
        try {
            File sessionFile = new File(sessionFilePath);
            File parentDir   = sessionFile.getParentFile();
            if (parentDir != null && !parentDir.exists()) {
                parentDir.mkdirs();
            }
            documents.write(sessionState, sessionFile);
            onDisk = content;
            DebugLogger.getInstance().debug("SessionStore", "Session saved to " + sessionFilePath);
            if (notOnDiskYet != null) {
                OutputFormatter.printInfo(notOnDiskYet);
                notOnDiskYet = null;
            }
        } catch (IOException e) {
            OutputFormatter.printError("Failed to save session: " + e.getMessage());
        }
    }

    /**
     * @param state a session
     * @return the session as JSON, without the {@code lastModified} stamp that every write changes
     */
    private JsonNode contentOf(SessionState state) {
        return documents.contentOf(state);
    }

    /**
     * Closes the current session and opens an empty one.
     *
     * <p>Every run continues whatever is in {@code session.json} from the directory it was started
     * in — see {@link #loadSession()} for the one gate on that — which is right for a tool invoked
     * mostly one command at a time, and leaves no way to draw a line under a conversation. Without
     * one, a session accumulates for as long as the install lasts, and the quarter of the context
     * window a resume spends on history goes on turns from a different piece of work entirely.</p>
     *
     * <p>The session being left is written out first and stays in the archive, so it is still there
     * for {@code --resume}.</p>
     *
     * @return the identifier of the new session
     */
    public synchronized String startNewSession() {
        saveSession();
        stopTheOldSessionsReminders();
        initializeDefaultSession();
        resumed = false;
        persist(WhenEmpty.WRITE);
        return sessionState.getSessionId();
    }

    /**
     * Stops the timers the session being left had standing.
     *
     * <p>A timer is a note the run left itself -- "check whether the build finished" -- and it is
     * legible only beside the conversation that wrote it. The registry is keyed by scope and
     * everything the person at the terminal drives shares one, so without this every standing timer
     * followed the user into the next conversation: check-ins about work it had never heard of,
     * counted against a limit it had not set, addressed by ids it had never been shown.</p>
     */
    private void stopTheOldSessionsReminders() {
        timers.cancelAll();
    }

    /**
     * Whether this process restored a previous session rather than starting one.
     *
     * <p>Read when a run seeds its transcript: restored history belongs in the prompt of a run the
     * user asked to continue, and nowhere else. Seeding it unconditionally would drag the previous
     * invocation's conversation into every unrelated command that followed it.</p>
     *
     * @return {@code true} after a successful {@code --continue} or {@code --resume}
     */
    public synchronized boolean isResumed() {
        return resumed;
    }

    /**
     * The conversation so far.
     *
     * <p>A copy. The list itself is appended to from command threads under this monitor, and handing
     * it out live would let a caller walk it while another turn was being recorded — which is a
     * {@link java.util.ConcurrentModificationException} in whichever thread happened to be reading,
     * and the readers are exactly the paths that rebuild a resumed prompt.</p>
     *
     * @return the entries, oldest first
     */
    public synchronized List<String> getConversationHistory() {
        return new ArrayList<>(sessionState.getConversationHistory());
    }

    /**
     * Appends one interaction to the session log.
     *
     * <p>Synchronized on the same monitor as {@link #saveSession()}, which serialises the whole
     * session to JSON. Appending from a command thread while the shutdown hook or another command
     * was mid-serialisation would be a concurrent modification of the very list being written.</p>
     *
     * @param interaction the text to record
     */
    public synchronized void addToConversationHistory(String interaction) {
        if (interaction == null || interaction.isBlank()) {
            return;
        }
        List<String> history = sessionState.getConversationHistory();
        // A retried or reformatted turn produces the same text again. Recorded verbatim, one
        // exchange can become many identical lines -- restoring which tells a resumed model the
        // same sentence over and over and crowds out the turns that differ.
        if (!history.isEmpty() && interaction.equals(history.get(history.size() - 1))) {
            return;
        }
        history.add(interaction);
        trimConversationHistory(history);
    }

    /**
     * Records the user's own turn.
     *
     * <p>With only model responses recorded, a restored "conversation" would be one half of one: a
     * list of answers with none of the questions. A model resuming would see what it had said and
     * no indication of what it had been asked.</p>
     *
     * <p>Taken from the command layer rather than from {@code CompletionService}, because at the point a
     * completion is sent the "user prompt" is the whole rendered transcript — recording that would
     * store the history inside itself and grow quadratically.</p>
     *
     * @param request what the user actually asked for
     */
    public synchronized void addUserRequest(String request) {
        if (request == null || request.isBlank()) {
            return;
        }
        addToConversationHistory(USER_TURN + request.strip());
    }

    /**
     * The person's most recent turns, as {@link #addUserRequest} recorded them.
     *
     * @param count how many to return at most
     * @return the turns without their marker, oldest first
     */
    public synchronized List<String> recentUserRequests(int count) {
        List<String> history = sessionState.getConversationHistory();
        List<String> found   = new ArrayList<>();
        for (int i = history.size() - 1; i >= 0 && found.size() < count; i--) {
            String entry = history.get(i);
            if (entry != null && entry.startsWith(USER_TURN)) {
                found.add(0, entry.substring(USER_TURN.length()));
            }
        }
        return found;
    }

    /**
     * How much of a session's conversation is worth keeping on disk.
     *
     * <p>Derived, not chosen. {@link ResumedContext} reopens at most
     * {@link ResumedContext#BUDGET_SHARE} of the prompt budget, so history beyond that can never be
     * handed back to a model — keeping it stores bytes that by construction cannot be read.</p>
     *
     * <p>The multiplier is the one part that is a judgement: a session outlives the model it was
     * started under, and someone who switches to a larger context window should find history there
     * to restore rather than a file already trimmed to the smaller model's shape. Four times the
     * current model's restorable share covers that without being unbounded.</p>
     *
     * <p>A bound is needed at all only because a session is not recreated within its directory —
     * every run there continues the one in {@code session.json}, and the whole file is rewritten on
     * every save. Unbounded, that is unbounded disk and per-save work that grows with the age of
     * the session.</p>
     *
     * @return the character ceiling for the stored conversation
     */
    int maxHistoryChars() {
        int restorableTokens = (int) (windowTokens.getAsInt() * ResumedContext.BUDGET_SHARE);
        return Math.max(MINIMUM_HISTORY_CHARS,
                        TokenEstimator.charsFor(restorableTokens) * MODEL_CHANGE_HEADROOM);
    }

    /** Room for a later move to a larger-context model; see {@link #maxHistoryChars()}. */
    private static final int MODEL_CHANGE_HEADROOM = 4;

    /**
     * Floor for {@link #maxHistoryChars()}.
     *
     * <p>A small window, such as a local model's, would trim the session to what that model can
     * restore, and throw away context that a model with a larger window could hold later.</p>
     */
    private static final int MINIMUM_HISTORY_CHARS = 65_536;

    private void trimConversationHistory(List<String> history) {
        long total = 0;
        for (String entry : history) {
            total += entry == null ? 0 : entry.length();
        }
        int ceiling = maxHistoryChars();
        while (total > ceiling && history.size() > 1) {
            String removed = history.remove(0);
            total -= removed == null ? 0 : removed.length();
        }
    }

    /**
     * The session's todo list.
     *
     * <h2>Why this is a copy, and under the monitor</h2>
     *
     * <p>Everything else that reaches into the session takes this monitor, because
     * {@link #persist()} serialises the whole session to JSON under it and a list being appended to
     * while Jackson walks it is a {@link java.util.ConcurrentModificationException} -- which is not
     * an {@link IOException}, so it escapes {@code saveSession} and ends whatever asked for the
     * save. The todo list is written from more places than one: {@code TodoWriteCommand}, the
     * agent's todo tools, {@code ChatCommand}, and every worker in a run, so it is copied under the
     * monitor for the same reason {@link #getConversationHistory()} is.</p>
     *
     * <p>Every reader builds a new list rather than editing the one it is given, so the copy costs
     * nothing and makes the session's state the session's.</p>
     *
     * @return the todo items, in order; never {@code null}
     */
    public synchronized List<TodoItem> getTodoList() {
        return new ArrayList<>(sessionState.getTodoList());
    }

    /**
     * Replaces the session's todo list.
     *
     * @param todoList the items to keep; stored as a copy so the caller's list stays the caller's
     */
    public synchronized void setTodoList(
            List<TodoItem> todoList) {
        sessionState.setTodoList(todoList == null ? new ArrayList<>() : new ArrayList<>(todoList));
    }

    public synchronized String getCurrentSessionId() {
        return sessionState.getSessionId();
    }

    /**
     * The session as it stands, as a snapshot.
     *
     * <h2>Why the live object is not handed out</h2>
     *
     * <p>It is the object {@link #persist()} serialises, and handing it to a caller that is not
     * holding this monitor would let that caller read -- or a worker write -- a list Jackson was part-way
     * through. A snapshot answers what the callers actually ask it: how the session is identified,
     * when it began, and how much is in it.</p>
     *
     * @return a copy of the session state; changes to it do not reach the session
     */
    public synchronized SessionState getSessionState() {
        SessionState snapshot = new SessionState();
        snapshot.setSessionId(sessionState.getSessionId());
        snapshot.setCreatedAt(sessionState.getCreatedAt());
        snapshot.setLastModified(sessionState.getLastModified());
        snapshot.setConversationHistory(new ArrayList<>(sessionState.getConversationHistory()));
        snapshot.setTodoList(new ArrayList<>(sessionState.getTodoList()));
        snapshot.setTranscript(new ArrayList<>(sessionState.getTranscript()));
        snapshot.setResumePoint(sessionState.getResumePoint());
        snapshot.setProject(sessionState.getProject());
        return snapshot;
    }

    /**
     * Archives the current session into the session history directory and reports the
     * outcome to the user.
     */
    public synchronized void saveSessionToHistory() {
        if (sessionState != null) {
            // saveSession() stamps its own; this is the one entry that archives without it.
            sessionState.setLastModified(clock.millis());
        }
        archiveAnnounced();
    }

    /**
     * Writes the current session into the session history directory and prunes the history down
     * to {@link #MAX_SESSION_HISTORY_FILES} entries. The outcome is recorded at debug level only,
     * so that the archive taken on every save stays quiet.
     */
    private synchronized void archiveQuietly() {
        if (sessionState == null) {
            return;
        }
        String sessionId = sessionState.getSessionId();
        try {
            archive.store(sessionState);
        } catch (IOException e) {
            debug("Failed to archive session to history: " + e.getMessage());
            return;
        }
        debug("Session archived with ID: " + sessionId);
        archive.prune(sessionId);
    }

    /**
     * Writes the current session into the session history directory, reports the outcome to the
     * user, and prunes the history down to {@link #MAX_SESSION_HISTORY_FILES} entries.
     */
    private synchronized void archiveAnnounced() {
        if (sessionState == null) {
            return;
        }
        String sessionId = sessionState.getSessionId();
        try {
            archive.store(sessionState);
        } catch (IOException e) {
            OutputFormatter.printError("Failed to save session to history: " + e.getMessage());
            return;
        }
        OutputFormatter.printSuccess("Session saved with ID: " + sessionId);
        archive.prune(sessionId);
    }

    /**
     * Opens an archived session in place of the current one.
     *
     * @param sessionId the session to open
     * @return whether it was opened; the reason it was not has been reported
     */
    public boolean loadSessionById(String sessionId) {
        SessionState loaded = readArchived(sessionId);
        if (loaded == null) {
            return false;
        }
        switchTo(loaded);
        OutputFormatter.printSuccess("Loaded session: " + sessionId);
        return true;
    }

    /**
     * Reads a session from the archive, reporting why when it cannot.
     *
     * <p>Nothing here touches the session in memory: failing to read the session that was asked
     * for is no reason to discard the session already open.</p>
     *
     * @param sessionId the session asked for
     * @return the session, or {@code null} when it is missing or unreadable
     */
    private SessionState readArchived(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            OutputFormatter.printError("Session not found: " + sessionId);
            return null;
        }
        File sessionFile = archive.fileFor(sessionId);
        if (!sessionFile.exists()) {
            OutputFormatter.printError("Session not found: " + sessionId);
            return null;
        }
        SessionState loaded = documents.read(sessionFile);
        if (loaded == null) {
            OutputFormatter.printError("Failed to load session: " + sessionId
                                       + " contains no session data");
        }
        return loaded;
    }

    /** Saves the session being left and makes {@code loaded} the current one. */
    private synchronized void switchTo(SessionState loaded) {
        // The session being left keeps its own scrollback; see persist().
        saveSession();
        stopTheOldSessionsReminders();
        sessionState = loaded;
        resumed      = true;
        notOnDiskYet = null;
        // Leaving a session stopped its timers, and they were never set for this one, so a
        // resume has to set them again whichever process saved the point.
        if (loaded.getResumePoint() != null) {
            loaded.setResumePoint(loaded.getResumePoint().withTimersNotSet());
        }
        persist(WhenEmpty.WRITE); // make it the current session
    }

    /**
     * Returns the most recently modified session that can be read back as a
     * {@link SessionState} and holds something to continue.
     * <p>
     * Files in the history directory that do not parse as a session (for example
     * structured logs written by another component, or a truncated document) are skipped
     * with a debug-level note and the scan continues with the next candidate, so a single
     * foreign file cannot prevent a session from being restored.
     *
     * @return the most recent readable session, or {@code null} if there is none
     */
    public SessionState getMostRecentSession() {
        return archive.mostRecent();
    }

    /**
     * Lists the most recent readable sessions, newest first.
     * <p>
     * Unreadable or foreign documents are skipped and the scan continues, so the returned
     * list contains up to {@code limit} genuine sessions even when the directory also
     * holds files written by other components.
     *
     * @param limit maximum number of sessions to return; values below one yield an empty list
     * @return the sessions, newest first
     */
    public List<SessionState> listRecentSessions(int limit) {
        return archive.recent(limit);
    }

    private static void debug(String message) {
        DebugLogger.getInstance().debug("SessionStore", message);
    }
}
