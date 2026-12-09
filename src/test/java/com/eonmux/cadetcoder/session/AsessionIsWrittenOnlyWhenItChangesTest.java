package com.eonmux.cadetcoder.session;

import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A run that does not change the session does not write it.
 *
 * <p><b>The defects</b>: the exit of every run saved the session, and every save wrote it with a
 * new {@code lastModified}. A {@code cadet --version} in one project archived the session of
 * another again, which moved it in the recency order {@code --continue} reads, and replaced
 * {@code session.json} with a new empty session. That empty session was archived too, as the newest
 * file, so a {@code --continue} after it continued nothing. Of fifty archived sessions on one
 * machine, twenty-nine were empty, and the archive keeps fifty.</p>
 */
public class AsessionIsWrittenOnlyWhenItChangesTest {

    private static final FileTime LONG_AGO = FileTime.fromMillis(1_000_000_000_000L);

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private final ObjectMapper mapper = new ObjectMapper();

    private TestOutputCapture           output;
    private Path                        baseDir;
    private Path                        archive;
    private TestServices                services;

    @Before
    public void setUp() throws Exception {
        baseDir = tempFolder.getRoot().toPath();
        archive = baseDir.resolve("sessions");
        Files.createDirectories(archive);

        services = TestServices.create(baseDir);

        output = new TestOutputCapture();
    }

    @After
    public void tearDown() {
        output.restore();
    }

    @Test
    public void nothingIsStartedUntilSomethingAsksForTheSession() {
        assertThat(services.services().session().ifMade()).isEmpty();
        SessionStore started = services.session();
        assertThat(services.services().session().ifMade()).containsSame(started);
    }

    @Test
    public void aSessionReadAndSavedUnchangedIsNotWritten() throws Exception {
        writeSession(baseDir.resolve("session.json"), "session-here",
                     List.of("User: work"), ResumePoint.projectHere());
        archiveCopy("session-here", List.of("User: work"), ResumePoint.projectHere());
        Path current  = baseDir.resolve("session.json");
        Path archived = archive.resolve("session-here.json");
        Files.setLastModifiedTime(current, LONG_AGO);
        Files.setLastModifiedTime(archived, LONG_AGO);

        services.session().saveSession();

        assertThat(Files.getLastModifiedTime(current)).isEqualTo(LONG_AGO);
        assertThat(Files.getLastModifiedTime(archived)).isEqualTo(LONG_AGO);
    }

    @Test
    public void aSessionThatChangedIsWritten() throws Exception {
        writeSession(baseDir.resolve("session.json"), "session-here",
                     List.of("User: work"), ResumePoint.projectHere());

        SessionStore sessions = services.session();
        sessions.addUserRequest("more work");
        sessions.saveSession();

        SessionState saved = mapper.readValue(baseDir.resolve("session.json").toFile(),
                                              SessionState.class);
        assertThat(saved.getConversationHistory()).containsExactly("User: work", "User: more work");
        assertThat(archive.resolve("session-here.json")).exists();
    }

    /** The case from the recorded machine: a {@code --version} run in a second project. */
    @Test
    public void anotherDirectorysSessionIsLeftAsItIsByArunThatDidNotUseIt() throws Exception {
        writeSession(baseDir.resolve("session.json"), "session-elsewhere",
                     List.of("User: work over there"), "/somewhere/else");
        archiveCopy("session-elsewhere", List.of("User: work over there"), "/somewhere/else");
        Path archived = archive.resolve("session-elsewhere.json");
        Files.setLastModifiedTime(archived, LONG_AGO);

        services.session().saveSession();

        SessionState current = mapper.readValue(baseDir.resolve("session.json").toFile(),
                                                SessionState.class);
        assertThat(current.getSessionId())
                .as("the next run over there carries on its own conversation")
                .isEqualTo("session-elsewhere");
        assertThat(Files.getLastModifiedTime(archived)).isEqualTo(LONG_AGO);
        assertThat(archive.toFile().list()).containsExactly("session-elsewhere.json");
        assertThat(output.getAllOutput()).doesNotContain("starting a new session");
    }

    @Test
    public void aNewSessionTheUserSwitchedToIsWrittenThoughItIsEmpty() throws Exception {
        writeSession(baseDir.resolve("session.json"), "session-here",
                     List.of("User: work"), ResumePoint.projectHere());

        String fresh = services.session().startNewSession();

        SessionState current = mapper.readValue(baseDir.resolve("session.json").toFile(),
                                                SessionState.class);
        assertThat(current.getSessionId()).isEqualTo(fresh);
        assertThat(archive.resolve(fresh + ".json"))
                .as("archived, so the session listing shows the session the user is in")
                .exists();
    }

    @Test
    public void continuingSkipsAnEmptySessionThoughItIsNewer() throws Exception {
        archiveCopy("session-with-work", List.of("User: real work"), ResumePoint.projectHere());
        Files.setLastModifiedTime(archive.resolve("session-with-work.json"), LONG_AGO);
        archiveCopy("session-empty", List.of(), ResumePoint.projectHere());

        SessionState recent = services.session().getMostRecentSession();

        assertThat(recent.getSessionId()).isEqualTo("session-with-work");
    }

    @Test
    public void pruningRemovesEmptySessionsBeforeOnesThatHoldWork() throws Exception {
        int withWork = SessionStore.MAX_SESSION_HISTORY_FILES - 1;
        for (int i = 0; i < withWork; i++) {
            String id = String.format("session-work-%03d", i);
            archiveCopy(id, List.of("User: task " + i), ResumePoint.projectHere());
            Files.setLastModifiedTime(archive.resolve(id + ".json"),
                                      FileTime.fromMillis(LONG_AGO.toMillis() + i));
        }
        for (int i = 0; i < 3; i++) {
            archiveCopy("session-empty-" + i, List.of(), ResumePoint.projectHere());
        }

        SessionStore sessions = services.session();
        sessions.addUserRequest("the newest work");
        sessions.saveSession();

        File[] left = archive.toFile().listFiles();
        assertThat(left).hasSize(SessionStore.MAX_SESSION_HISTORY_FILES);
        assertThat(left).extracting(File::getName).noneMatch(name -> name.startsWith("session-empty"));
    }

    private void archiveCopy(String id, List<String> history, String project) throws Exception {
        writeSession(archive.resolve(id + ".json"), id, history, project);
    }

    private void writeSession(Path file, String id, List<String> history, String project)
            throws Exception {
        SessionState state = new SessionState();
        state.setSessionId(id);
        state.setCreatedAt(1L);
        state.setLastModified(1L);
        state.setConversationHistory(new ArrayList<>(history));
        state.setProject(project);
        mapper.writeValue(file.toFile(), state);
    }
}
