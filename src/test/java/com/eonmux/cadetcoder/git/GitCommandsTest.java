package com.eonmux.cadetcoder.git;

import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.commands.PushCommand;
import com.eonmux.cadetcoder.commands.UndoCommand;
import com.eonmux.cadetcoder.config.SecurityConfig;
import com.eonmux.cadetcoder.security.PermissionModes;
import com.eonmux.cadetcoder.security.ReadOnlyGuard;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.ui.ConsoleNotices;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.junit.*;
import org.mockito.*;

import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

public class GitCommandsTest {

    @Mock
    private GitIntegration mockGitIntegration;

    private TestOutputCapture outputCapture;
    private AutoCloseable     mocks;

    /** What a run that is not read-only lets a command do. */
    private final ReadOnlyGuard readOnly =
            new ReadOnlyGuard(new PermissionModes(new SecurityConfig()),
                              new ConsoleNotices());

    @Before
    public void setUp() throws Exception {
        mocks         = MockitoAnnotations.openMocks(this);
        outputCapture = new TestOutputCapture();
    }

    /** @return the repository, as a run inside one is handed it */
    private Supplier<Optional<GitIntegration>> aRepository() {
        return () -> Optional.of(mockGitIntegration);
    }

    /** @return the repository's absence, as a run outside one is handed it */
    private static Supplier<Optional<GitIntegration>> noRepository() {
        return Optional::empty;
    }

    @After
    public void tearDown() throws Exception {
        outputCapture.restore();
        if (mocks != null) {
            mocks.close();
        }
    }

    @Test
    public void testPushCommand_Execute() throws Exception {
        PushCommand command = new PushCommand(readOnly, aRepository(), ManualTicker.standing());
        int         result  = command.execute(new String[0]);

        assertThat(result).isEqualTo(0);
        verify(mockGitIntegration).push(PushOptions.ORDINARY);
    }

    @Test
    public void testPushCommand_GitNotAvailable() throws Exception {
        PushCommand command = new PushCommand(readOnly, noRepository(), ManualTicker.standing());
        int         result  = command.execute(new String[0]);

        assertThat(result).isEqualTo(1);
        assertThat(outputCapture.getStderr()).contains("Git is not available in this directory");
    }

    @Test
    public void testPushCommand_GitException() throws Exception {
        doThrow(new GitAPIException("Push failed") {
        }).when(mockGitIntegration).push(PushOptions.ORDINARY);

        PushCommand command = new PushCommand(readOnly, aRepository(), ManualTicker.standing());
        int         result  = command.execute(new String[0]);

        assertThat(result).isEqualTo(1);
        assertThat(outputCapture.getStderr()).contains("Failed to push: Push failed");
    }

    @Test
    public void testPushCommand_Description() {
        PushCommand command = new PushCommand(readOnly, noRepository(), ManualTicker.standing());
        assertThat(command.getDescription()).isEqualTo("Push commits to the remote");
    }

    @Test
    public void testPushCommand_Usage() {
        PushCommand command = new PushCommand(readOnly, noRepository(), ManualTicker.standing());
        assertThat(command.getUsage()).contains("push");
    }

    @Test
    public void testUndoCommand_Execute() throws Exception {
        UndoCommand command = new UndoCommand(readOnly, aRepository());
        // Default behavior is to undo edits; --force skips the new confirmation guard.
        int result = command.execute(new String[] {"--force"});

        assertThat(result).isEqualTo(0);
        verify(mockGitIntegration).undo("HEAD");
    }

    @Test
    public void testUndoCommand_UndoEditWithException() throws Exception {
        doThrow(new org.eclipse.jgit.api.errors.JGitInternalException("Undo failed")).when(mockGitIntegration).undo("HEAD");

        UndoCommand command = new UndoCommand(readOnly, aRepository());
        int         result  = command.execute(new String[] {"--force"});

        // A genuine undo failure (a hard reset to HEAD only throws on a real problem)
        // now reports failure with exit code 1 instead of masking it as success.
        assertThat(result).isEqualTo(1);
        assertThat(outputCapture.getAllOutput()).contains("No changes to undo or operation failed");
    }

    @Test
    public void testUndoCommand_GitNotAvailable() throws Exception {
        UndoCommand command = new UndoCommand(readOnly, noRepository());
        int         result  = command.execute(new String[0]);

        assertThat(result).isEqualTo(1);
        assertThat(outputCapture.getStderr()).contains("Git is not available in this directory");
    }

    @Test
    public void testUndoCommand_UndoCommit() throws Exception {
        when(mockGitIntegration.getLatestCommitHash()).thenReturn("abc123");

        UndoCommand command = new UndoCommand(readOnly, aRepository());
        int         result  = command.execute(new String[] {"-c", "-f"});

        assertThat(result).isZero();
        verify(mockGitIntegration).undo("HEAD~1");
    }

    @Test
    public void testUndoCommand_Description() {
        UndoCommand command = new UndoCommand(readOnly, noRepository());
        assertThat(command.getDescription()).isEqualTo("Undo the last commit or discard all uncommitted changes");
    }

    @Test
    public void testUndoCommand_Usage() {
        UndoCommand command = new UndoCommand(readOnly, noRepository());
        assertThat(command.getUsage()).contains("undo [-c|--commit] [-e|--edit]");
    }
}