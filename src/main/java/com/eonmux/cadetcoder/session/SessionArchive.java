package com.eonmux.cadetcoder.session;

import com.eonmux.cadetcoder.logging.DebugLogger;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The session history directory: one document per session, named by its id, newest first.
 *
 * <p>Not thread-safe by itself: the {@link SessionStore} that owns it calls it under its own
 * monitor wherever the archive is written.</p>
 */
final class SessionArchive {

    /** Extension used for archived session-state documents. */
    private static final String SESSION_FILE_EXTENSION = ".json";

    /**
     * Deterministic recency ordering for session-history candidates: newest modification
     * time first, with the file name (which embeds the session creation timestamp) as a
     * stable tie-breaker so equal-timestamp files never order arbitrarily.
     */
    private static final Comparator<File> RECENCY_ORDER =
            Comparator.comparingLong(File::lastModified).reversed()
                      .thenComparing(File::getName, Comparator.reverseOrder());

    private final String           historyPath;
    private final SessionDocuments documents;
    /** When a new session is named, which is the moment at the front of its identifier. */
    private final Clock            clock;

    /**
     * @param historyPath the directory the sessions are kept in
     * @param documents   how a session document is read and written
     * @param clock       when a new session is named, which is the moment at the front of its
     *                    identifier
     */
    SessionArchive(String historyPath, SessionDocuments documents, Clock clock) {
        this.historyPath = historyPath;
        this.documents   = documents;
        this.clock       = Objects.requireNonNull(clock, "clock");
    }

    /** @return the archive file a session is kept in, whether or not it exists yet */
    File fileFor(String sessionId) {
        return new File(historyPath, sessionId + SESSION_FILE_EXTENSION);
    }

    /**
     * A name no other session is using.
     *
     * <h2>Why the timestamp is not enough on its own</h2>
     *
     * <p>The identifier is also the archive's file name, so two sessions sharing one means the
     * second silently writes over the first. {@code /session new} makes minting two in one
     * millisecond something a person can do, and the whole point of that command is that the
     * session being left is kept.</p>
     *
     * <p>The timestamp stays at the front, so the names still sort into the order the sessions were
     * created — which is what {@code RECENCY_ORDER} falls back on when two files share a
     * modification time.</p>
     *
     * @return the identifier for a new session
     */
    String newSessionId() {
        for (int attempt = 0; attempt < 100; attempt++) {
            String candidate = String.format("session-%d-%04x", clock.millis(),
                    ThreadLocalRandom.current().nextInt(0x10000));
            if (!fileFor(candidate).exists()) {
                return candidate;
            }
        }
        // Unreachable in practice; a name that cannot collide at all is better than looping.
        return "session-" + UUID.randomUUID();
    }

    /** @return whether the archive holds {@code state} exactly as it stands */
    boolean holdsExactly(SessionState state) {
        File archived = fileFor(state.getSessionId());
        if (!archived.isFile()) {
            return false;
        }
        SessionState held = documents.read(archived);
        return held != null && documents.contentOf(held).equals(documents.contentOf(state));
    }

    /**
     * Writes a session into the archive, in place of any earlier copy of it.
     *
     * @param state the session
     * @throws IOException when the directory cannot be created or the session cannot be written
     */
    void store(SessionState state) throws IOException {
        File historyDir = new File(historyPath);
        if (!historyDir.exists() && !historyDir.mkdirs() && !historyDir.isDirectory()) {
            throw new IOException("Unable to create session history directory: " + historyPath);
        }
        documents.write(state, fileFor(state.getSessionId()));
    }

    /**
     * Deletes archived sessions so that at most {@link SessionStore#MAX_SESSION_HISTORY_FILES}
     * remain.
     *
     * <p>Sessions that hold nothing go first, oldest first, and then the oldest of the rest, so that
     * empty sessions can never push conversations out of the archive.</p>
     *
     * <p>Only documents that actually deserialize as a {@link SessionState} are removed, so
     * unrelated files that happen to share the directory are never destroyed, and the currently
     * active session is always retained and counted first. Deletion failures are tolerated: they
     * are recorded at debug level and pruning continues with the next candidate.</p>
     *
     * @param activeSessionId identifier of the session that must never be pruned
     */
    void prune(String activeSessionId) {
        List<File> candidates = files();
        if (candidates.size() <= SessionStore.MAX_SESSION_HISTORY_FILES) {
            return;
        }
        List<File> kept = inKeepingOrder(candidates, activeSessionId);
        if (kept.size() <= SessionStore.MAX_SESSION_HISTORY_FILES) {
            return;
        }
        for (File candidate : kept.subList(SessionStore.MAX_SESSION_HISTORY_FILES, kept.size())) {
            delete(candidate);
        }
    }

    /**
     * The sessions among {@code candidates}, most worth keeping first: the active one, then those
     * holding something newest first, then the empty ones newest first.
     */
    private List<File> inKeepingOrder(List<File> candidates, String activeSessionId) {
        String     activeFileName = activeSessionId == null ? null
                                                            : activeSessionId + SESSION_FILE_EXTENSION;
        List<File> kept           = new ArrayList<>();
        List<File> empty          = new ArrayList<>();
        for (File candidate : candidates) {
            SessionState state = documents.read(candidate);
            if (state == null) {
                // Not one of ours (or unreadable): leave it alone rather than deleting a file
                // this component does not own.
                continue;
            }
            if (candidate.getName().equals(activeFileName)) {
                kept.add(0, candidate);
            } else {
                (state.holdsNothing() ? empty : kept).add(candidate);
            }
        }
        kept.addAll(empty);
        return kept;
    }

    private static void delete(File candidate) {
        try {
            if (Files.deleteIfExists(candidate.toPath())) {
                debug("Pruned old session file: " + candidate.getName());
            }
        } catch (IOException | SecurityException e) {
            debug("Failed to prune session file " + candidate.getName() + ": " + e.getMessage());
        }
    }

    /**
     * The most recently modified session that can be read back and holds something to continue.
     *
     * <p>Files that do not parse as a session are skipped and the scan continues, so a single
     * foreign file cannot prevent a session from being restored. An empty session is skipped too:
     * continuing it continues nothing.</p>
     *
     * @return the session, or {@code null} if there is none
     */
    SessionState mostRecent() {
        for (File candidate : files()) {
            SessionState session = documents.read(candidate);
            if (session != null && !session.holdsNothing()) {
                return session;
            }
        }
        return null;
    }

    /**
     * The most recent readable sessions, newest first.
     *
     * @param limit maximum number of sessions to return; values below one yield an empty list
     * @return the sessions, newest first
     */
    List<SessionState> recent(int limit) {
        List<SessionState> sessions = new ArrayList<>();
        if (limit < 1) {
            return sessions;
        }
        for (File candidate : files()) {
            SessionState session = documents.read(candidate);
            if (session != null) {
                sessions.add(session);
                if (sessions.size() >= limit) {
                    break;
                }
            }
        }
        return sessions;
    }

    /**
     * Every JSON document in the session history directory, ordered newest first.
     *
     * @return the candidate files, newest first; never {@code null}
     */
    private List<File> files() {
        File historyDir = new File(historyPath);
        if (!historyDir.exists() || !historyDir.isDirectory()) {
            return Collections.emptyList();
        }
        File[] sessionFiles = historyDir.listFiles(
                (dir, name) -> name.endsWith(SESSION_FILE_EXTENSION) && new File(dir, name).isFile());
        if (sessionFiles == null || sessionFiles.length == 0) {
            return Collections.emptyList();
        }
        List<File> candidates = new ArrayList<>(Arrays.asList(sessionFiles));
        candidates.sort(RECENCY_ORDER);
        return candidates;
    }

    private static void debug(String message) {
        DebugLogger.getInstance().debug("SessionStore", message);
    }
}
