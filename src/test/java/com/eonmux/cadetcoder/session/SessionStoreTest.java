package com.eonmux.cadetcoder.session;

import com.eonmux.cadetcoder.testing.TestClock;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.testing.TestSurroundings;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

public class SessionStoreTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private SessionStore sessionStore;
    private Path           sessionFile;

    @Before
    public void setUp() {
        // Session file should be in the base directory
        sessionFile = tempFolder.getRoot().toPath().resolve("session.json");
    }

    @Test
    public void testSessionManager_SaveAndLoad() throws Exception {
        sessionStore = TestServices.create(tempFolder.getRoot().toPath()).session();

        // Set data
        sessionStore.addToConversationHistory("User: test");
        sessionStore.addToConversationHistory("AI: response");

        // Add todos
        List<TodoItem> todos = List.of(
                new TodoItem("1", "Task 1", TodoItem.Status.PENDING, TodoItem.Priority.HIGH));
        sessionStore.setTodoList(todos);

        // Save session
        sessionStore.saveSession();

        // Verify file exists
        assertThat(sessionFile).exists();

        // A later run over the same directory reads it back
        SessionStore newManager = TestServices.create(tempFolder.getRoot().toPath()).session();

        // Verify loaded data
        assertThat(newManager.getConversationHistory())
                .containsExactly("User: test", "AI: response");
        assertThat(newManager.getTodoList()).hasSize(1);
        assertThat(newManager.getTodoList().get(0).getContent()).isEqualTo("Task 1");
    }

    @Test
    public void testSessionManager_EmptySession() {
        sessionStore = TestServices.create(tempFolder.getRoot().toPath()).session();

        // Verify defaults
        assertThat(sessionStore.getConversationHistory()).isEmpty();
        assertThat(sessionStore.getTodoList()).isEmpty();
        assertThat(sessionStore.getTranscript()).isEmpty();
    }

    @Test
    public void testSessionManager_CorruptedSessionFile() throws Exception {
        TestServices services = TestServices.create(tempFolder.getRoot().toPath());

        // Create corrupted session file
        Files.createDirectories(sessionFile.getParent());
        Files.writeString(sessionFile, "{ invalid json }");

        // Opening it should handle the corrupted file gracefully
        sessionStore = services.session();

        // Should initialize with defaults
        assertThat(sessionStore.getConversationHistory()).isEmpty();
        assertThat(sessionStore.getTodoList()).isEmpty();
    }

    @Test
    public void testSessionManager_UpdateOperations() {
        sessionStore = TestServices.create(tempFolder.getRoot().toPath()).session();

        // Test conversation history
        sessionStore.addToConversationHistory("Message 1");
        sessionStore.addToConversationHistory("Message 2");
        List<String> history = sessionStore.getConversationHistory();
        assertThat(history).hasSize(2);
        assertThat(history).containsExactly("Message 1", "Message 2");
    }

    @Test
    public void aNewSessionIsNamedAndStampedWithTheMomentItBegan() {
        TestClock clock = TestClock.standing();

        SessionState began = TestServices.create(tempFolder.getRoot().toPath(),
                                                 TestSurroundings.at(clock))
                                         .session().getSessionState();

        assertThat(began.getCreatedAt()).isEqualTo(clock.millis());
        assertThat(began.getLastModified()).isEqualTo(clock.millis());
        assertThat(began.getSessionId()).startsWith("session-" + clock.millis() + "-");
    }

    @Test
    public void savingToHistoryStampsTheMomentOfTheSave() throws Exception {
        TestClock    clock = TestClock.standing();
        long         began = clock.millis();
        SessionStore store = TestServices.create(tempFolder.getRoot().toPath(),
                                                 TestSurroundings.at(clock)).session();
        store.addUserRequest("kept");
        long saved = clock.advance(Duration.ofHours(1)).toEpochMilli();

        store.saveSessionToHistory();

        SessionState archived = new ObjectMapper().readValue(
                tempFolder.getRoot().toPath().resolve("sessions")
                          .resolve(store.getCurrentSessionId() + ".json").toFile(),
                SessionState.class);
        assertThat(archived.getLastModified()).isEqualTo(saved);
        assertThat(archived.getCreatedAt()).isEqualTo(began);
    }

    @Test
    public void testSessionManager_OnePerRun() {
        TestServices services = TestServices.create(tempFolder.getRoot().toPath());

        // Every caller in one run is handed the same session
        SessionStore instance1 = services.session();
        SessionStore instance2 = services.services().session().get();

        assertThat(instance1).isSameAs(instance2);
    }

    /** The scrollback is a convenience: a source that fails to give it costs nothing else. */
    @Test
    public void aScrollbackThatCannotBeTakenStillLeavesTheConversationSaved() {
        sessionStore = TestServices.create(tempFolder.getRoot().toPath()).session();
        sessionStore.setTranscriptSource(() -> {
            throw new IllegalStateException("the screen is gone");
        });
        sessionStore.addToConversationHistory("User: keep this");

        sessionStore.saveSession();

        assertThat(sessionFile).exists();
        assertThat(TestServices.create(tempFolder.getRoot().toPath()).session()
                               .getConversationHistory())
                .containsExactly("User: keep this");
    }
}
