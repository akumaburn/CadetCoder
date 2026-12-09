package com.eonmux.cadetcoder.session;

import com.eonmux.cadetcoder.testing.TestClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static com.eonmux.cadetcoder.session.SessionDocumentsTest.session;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The session history directory.
 *
 * <p>Locks the recency order sessions are listed in, that an empty session is never the one
 * continued, that pruning keeps the active session and removes empty sessions before ones that hold
 * something, that files which are not sessions are never removed, and that new identifiers do not
 * collide with an archived session and begin with the moment they were made.</p>
 */
class SessionArchiveTest {

    @TempDir
    Path dir;

    /** The moment the archive names new sessions at. */
    private static final Instant NAMED_AT = Instant.parse("2026-03-01T09:00:00Z");

    private SessionArchive archive;
    private long           lastModified = 1_000_000_000_000L;

    @BeforeEach
    void openArchive() {
        archive = new SessionArchive(dir.resolve("sessions").toString(), new SessionDocuments(),
                                     TestClock.at(NAMED_AT));
    }

    @Test
    void sessionsAreListedNewestFirst() throws IOException {
        storeAged(session("session-a", "one"));
        storeAged(session("session-b", "two"));
        storeAged(session("session-c", "three"));

        List<SessionState> recent = archive.recent(2);

        assertThat(recent).extracting(SessionState::getSessionId)
                          .containsExactly("session-c", "session-b");
    }

    @Test
    void aLimitBelowOneListsNothing() throws IOException {
        storeAged(session("session-a", "one"));

        assertThat(archive.recent(0)).isEmpty();
    }

    @Test
    void theMostRecentSessionSkipsOnesThatHoldNothing() throws IOException {
        storeAged(session("session-full", "something"));
        storeAged(session("session-empty"));

        SessionState found = archive.mostRecent();

        assertThat(found.getSessionId()).isEqualTo("session-full");
    }

    @Test
    void anArchiveWithNoDirectoryHoldsNothing() {
        assertThat(archive.mostRecent()).isNull();
        assertThat(archive.recent(5)).isEmpty();
    }

    @Test
    void theArchiveHoldsASessionOnlyAsItWasStored() throws IOException {
        SessionState state = session("session-a", "one");
        archive.store(state);

        boolean same = archive.holdsExactly(state);
        state.getConversationHistory().add("two");
        boolean changed = archive.holdsExactly(state);

        assertThat(same).isTrue();
        assertThat(changed).isFalse();
        assertThat(archive.holdsExactly(session("session-unknown", "x"))).isFalse();
    }

    @Test
    void pruningRemovesEmptySessionsFirstAndKeepsTheActiveOne() throws IOException {
        storeAged(session("session-active", "kept whatever its age"));
        for (int i = 0; i < SessionStore.MAX_SESSION_HISTORY_FILES - 1; i++) {
            storeAged(session(String.format("session-full-%03d", i), "turn"));
        }
        storeAged(session("session-empty-newest"));

        archive.prune("session-active");

        assertThat(archive.fileFor("session-active")).exists();
        assertThat(archive.fileFor("session-empty-newest")).doesNotExist();
        assertThat(sessionFiles()).hasSize(SessionStore.MAX_SESSION_HISTORY_FILES);
    }

    @Test
    void pruningNeverRemovesAFileThatIsNotASession() throws IOException {
        for (int i = 0; i <= SessionStore.MAX_SESSION_HISTORY_FILES; i++) {
            storeAged(session(String.format("session-%03d", i), "turn"));
        }
        Path foreign = Files.writeString(dir.resolve("sessions/aaa-log.json"), "{\"logType\": 1}");
        foreign.toFile().setLastModified(1L);

        archive.prune(null);

        assertThat(foreign).exists();
        assertThat(archive.fileFor("session-000")).doesNotExist();
        assertThat(sessionFiles()).hasSize(SessionStore.MAX_SESSION_HISTORY_FILES + 1);
    }

    @Test
    void aNewIdentifierIsNotOneTheArchiveHolds() throws IOException {
        archive.store(session("session-a", "one"));

        String id = archive.newSessionId();

        assertThat(id).startsWith("session-").isNotEqualTo("session-a");
        assertThat(archive.fileFor(id)).doesNotExist();
    }

    @Test
    void aNewIdentifierBeginsWithTheMomentItWasMade() {
        String id = archive.newSessionId();

        assertThat(id).matches("session-" + NAMED_AT.toEpochMilli() + "-[0-9a-f]{4}");
    }

    private void storeAged(SessionState state) throws IOException {
        archive.store(state);
        lastModified += 1_000;
        assertThat(archive.fileFor(state.getSessionId()).setLastModified(lastModified)).isTrue();
    }

    private File[] sessionFiles() {
        File[] files = dir.resolve("sessions").toFile().listFiles((d, name) -> name.endsWith(".json"));
        return files == null ? new File[0] : files;
    }
}
