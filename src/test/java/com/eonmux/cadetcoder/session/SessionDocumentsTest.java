package com.eonmux.cadetcoder.session;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Session documents on disk: recognised, read back, compared and written.
 *
 * <p>Locks that only a document naming a session and its start is read as one, that a session
 * written is read back unchanged and held at owner-only permissions with nothing left beside it,
 * and that two sessions differing only in when they were saved compare equal.</p>
 */
class SessionDocumentsTest {

    @TempDir
    Path dir;

    private final SessionDocuments documents = new SessionDocuments();

    @Test
    void aWrittenSessionIsReadBackAsItWas() throws IOException {
        SessionState state  = session("session-1", "User: hello");
        File         target = dir.resolve("session.json").toFile();

        documents.write(state, target);
        SessionState read = documents.read(target);

        assertThat(read).isNotNull();
        assertThat(read.getSessionId()).isEqualTo("session-1");
        assertThat(read.getConversationHistory()).containsExactly("User: hello");
    }

    @Test
    void aWriteLeavesOnlyTheSessionBehind() throws IOException {
        File target = dir.resolve("session.json").toFile();

        documents.write(session("session-1", "one"), target);
        documents.write(session("session-1", "two"), target);

        try (var listing = Files.list(dir)) {
            assertThat(listing).extracting(Path::getFileName).extracting(Path::toString)
                               .containsExactly("session.json");
        }
    }

    @Test
    void aWrittenSessionIsReadableByItsOwnerOnly() throws IOException {
        assumeTrue(Files.getFileStore(dir).supportsFileAttributeView("posix"));
        Path target = dir.resolve("session.json");

        documents.write(session("session-1", "secret"), target.toFile());

        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(target)))
                .isEqualTo("rw-------");
    }

    @Test
    void aDocumentThatDoesNotNameASessionIsNotOne() throws IOException {
        Path log     = Files.writeString(dir.resolve("log.json"),
                                         "{\"logType\": \"session\", \"startTime\": 1}");
        Path noStart = Files.writeString(dir.resolve("nostart.json"), "{\"sessionId\": \"s\"}");
        Path array   = Files.writeString(dir.resolve("array.json"), "[1, 2]");

        assertThat(documents.read(log.toFile())).isNull();
        assertThat(documents.read(noStart.toFile())).isNull();
        assertThat(documents.read(array.toFile())).isNull();
    }

    @Test
    void anEmptyOrBrokenFileIsNotASession() throws IOException {
        Path empty  = Files.writeString(dir.resolve("empty.json"), "");
        Path broken = Files.writeString(dir.resolve("broken.json"), "{\"sessionId\": ");

        assertThat(documents.read(empty.toFile())).isNull();
        assertThat(documents.read(broken.toFile())).isNull();
    }

    @Test
    void aPropertyThisBuildDoesNotKnowIsIgnored() throws IOException {
        Path newer = Files.writeString(dir.resolve("newer.json"),
                "{\"sessionId\": \"s\", \"createdAt\": 1, \"addedLater\": true}");

        SessionState read = documents.read(newer.toFile());

        assertThat(read).isNotNull();
        assertThat(read.getSessionId()).isEqualTo("s");
    }

    @Test
    void sessionsDifferingOnlyInWhenTheyWereSavedHaveTheSameContent() {
        SessionState earlier = session("session-1", "same");
        SessionState later   = session("session-1", "same");
        later.setLastModified(earlier.getLastModified() + 60_000);

        assertThat(documents.contentOf(later)).isEqualTo(documents.contentOf(earlier));
    }

    static SessionState session(String id, String... turns) {
        SessionState state = new SessionState();
        state.setSessionId(id);
        state.setCreatedAt(1_000L);
        state.setLastModified(2_000L);
        state.setConversationHistory(new ArrayList<>(List.of(turns)));
        state.setTodoList(new ArrayList<>());
        state.setTranscript(new ArrayList<>());
        return state;
    }
}
