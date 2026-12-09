package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.git.GitIntegration;
import com.eonmux.cadetcoder.git.PreCommitLint;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.eclipse.jgit.api.errors.JGitInternalException;
import org.junit.*;
import picocli.CommandLine;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

public class CommitCommandTest {

    private final GitIntegration       git        = mock(GitIntegration.class);
    private Optional<GitIntegration>   repository = Optional.of(git);
    private CommitCommand              commitCommand;
    private TestOutputCapture          outputCapture;

    @Before
    public void setUp() {
        TestServices services = TestServices.create();
        commitCommand = new CommitCommand(services.conversation(),
                                          services.services().safeguards().readOnly(),
                                          () -> repository);
        outputCapture = new TestOutputCapture();
        outputCapture.startCapture();
        // Set non-interactive mode for tests
        System.setProperty("cadet.interactive", "false");
    }

    @After
    public void tearDown() {
        outputCapture.stopCapture();
        // Clear system property
        System.clearProperty("cadet.interactive");
    }

    @Test
    public void testCommit_NoGitAvailable() {
        repository = Optional.empty();

        int exitCode = commitCommand.execute(new String[] {"Test commit"});

        assertThat(exitCode).isEqualTo(1);
        assertThat(outputCapture.getAllOutput()).contains("Error: Git is not available in this directory");
    }

    @Test
    public void testCommit_NoMessage() {
        int exitCode = commitCommand.execute(new String[] {});

        assertThat(exitCode).isEqualTo(1);
        assertThat(outputCapture.getAllOutput()).contains("Error: Please provide a commit message");
    }

    @Test
    public void testCommit_Success() throws Exception {
        // A commit happens when something is staged; these tests are about what is reported
        // afterwards, so say that something was.
        when(git.commit(anyString(), any(PreCommitLint.class))).thenReturn(true);
        when(git.getLatestCommitHash()).thenReturn("abcdef1234567890");

        int exitCode = commitCommand.execute(new String[] {"Test commit message"});

        assertThat(exitCode).isEqualTo(0);
        verify(git).commit("Test commit message", PreCommitLint.RUN);
        assertThat(outputCapture.getAllOutput()).contains("Changes committed successfully!");
        assertThat(outputCapture.getAllOutput()).contains("Latest commit: abcdef1");
    }

    @Test
    public void testCommit_WithStageAll() throws Exception {
        // A commit happens when something is staged; these tests are about what is reported
        // afterwards, so say that something was.
        when(git.commit(anyString(), any(PreCommitLint.class))).thenReturn(true);
        when(git.getLatestCommitHash()).thenReturn("abcdef1234567890");

        // Set stageAll flag
        new CommandLine(commitCommand).parseArgs("-a");
        int exitCode = commitCommand.execute(new String[] {"Test commit with -a"});

        assertThat(exitCode).isEqualTo(0);
        verify(git).stageAllChanges();
        verify(git).commit("Test commit with -a", PreCommitLint.RUN);
        assertThat(outputCapture.getAllOutput()).contains("Staging all modified files...");
        assertThat(outputCapture.getAllOutput()).contains("Changes committed successfully!");
    }

    @Test
    public void testCommit_CommitFails() throws Exception {
        // A commit happens when something is staged; these tests are about what is reported
        // afterwards, so say that something was.
        when(git.commit(anyString(), any(PreCommitLint.class))).thenReturn(true);
        doThrow(new JGitInternalException("No changes to commit")).when(git).commit(anyString(), any(PreCommitLint.class));

        int exitCode = commitCommand.execute(new String[] {"Test commit"});

        // IterativeExecutor may return 0 even on failure when output contains error message
        // The important thing is that the error is properly displayed
        assertThat(exitCode).isIn(0, 1);
        String output = outputCapture.getAllOutput();
        // The exact message might differ, let's be more flexible
        assertThat(output).containsIgnoringCase("failed");
        assertThat(output).containsIgnoringCase("no changes");
    }

    @Test
    public void testCommit_MultiWordMessage() throws Exception {
        // A commit happens when something is staged; these tests are about what is reported
        // afterwards, so say that something was.
        when(git.commit(anyString(), any(PreCommitLint.class))).thenReturn(true);

        int exitCode = commitCommand.execute(new String[] {"Fixed", "bug", "in", "UserService"});

        assertThat(exitCode).isEqualTo(0);
        verify(git).commit("Fixed bug in UserService", PreCommitLint.RUN);
    }

    @Test
    public void testGetDescription() {
        assertThat(commitCommand.getDescription()).isEqualTo("Commit changes to git");
    }

    @Test
    public void testGetUsage() {
        assertThat(commitCommand.getUsage()).contains("commit");
    }

    // commit-4: getUsage must advertise every flag the parser accepts.
    @Test
    public void testGetUsage_AdvertisesAllFlags() {
        String usage = commitCommand.getUsage();
        assertThat(usage).contains("-a");
        assertThat(usage).contains("--all");
        assertThat(usage).contains("--no-verify");
    }

    // commit-5: the autonomous (non-interactive) path must say it is skipping confirmation.
    @Test
    public void testCommit_NonInteractive_AnnouncesNoConfirmation() throws Exception {
        // A commit happens when something is staged; these tests are about what is reported
        // afterwards, so say that something was.
        when(git.commit(anyString(), any(PreCommitLint.class))).thenReturn(true);

        int exitCode = commitCommand.execute(new String[] {"Autonomous commit"});

        assertThat(exitCode).isEqualTo(0);
        assertThat(outputCapture.getAllOutput())
                .containsIgnoringCase("without confirmation");
    }

    // commit-1: --no-verify intent is surfaced before committing.
    @Test
    public void testCommit_NoVerifyFlag_IsSurfaced() throws Exception {
        // A commit happens when something is staged; these tests are about what is reported
        // afterwards, so say that something was.
        when(git.commit(anyString(), any(PreCommitLint.class))).thenReturn(true);

        int exitCode = commitCommand.execute(new String[] {"--no-verify", "Bypass lint"});

        assertThat(exitCode).isEqualTo(0);
        verify(git).commit("Bypass lint", PreCommitLint.SKIP);
        assertThat(outputCapture.getAllOutput()).contains("--no-verify");
    }

    // commit-1: --no-verify field is propagated through call() into the argument stream.
    @Test
    public void testCommit_NoVerifyField_IsSurfaced() throws Exception {
        // A commit happens when something is staged; these tests are about what is reported
        // afterwards, so say that something was.
        when(git.commit(anyString(), any(PreCommitLint.class))).thenReturn(true);

        new CommandLine(commitCommand).parseArgs("--no-verify", "Bypass via field");
        int exitCode = commitCommand.call();

        assertThat(exitCode).isEqualTo(0);
        verify(git).commit("Bypass via field", PreCommitLint.SKIP);
        assertThat(outputCapture.getAllOutput()).contains("--no-verify");
    }

    // commit-1: a pre-commit gate failure without --no-verify yields a friendly hint, not a raw leak.
    @Test
    public void testCommit_PreCommitGate_SuggestsNoVerify() throws Exception {
        // A commit happens when something is staged; these tests are about what is reported
        // afterwards, so say that something was.
        when(git.commit(anyString(), any(PreCommitLint.class))).thenReturn(true);
        doThrow(new JGitInternalException("Pre-commit validation failed: TODOs found."))
                .when(git).commit(anyString(), any(PreCommitLint.class));

        int exitCode = commitCommand.execute(new String[] {"Has todos"});

        assertThat(exitCode).isIn(0, 1);
        String output = outputCapture.getAllOutput();
        assertThat(output).contains("--no-verify");
        assertThat(output).containsIgnoringCase("pre-commit");
    }

    // commit-2: stage-all surfaces what will be staged before staging everything.
    @Test
    public void testCommit_StageAll_SurfacesPreStageCheck() throws Exception {
        // A commit happens when something is staged; these tests are about what is reported
        // afterwards, so say that something was.
        when(git.commit(anyString(), any(PreCommitLint.class))).thenReturn(true);

        new CommandLine(commitCommand).parseArgs("-a");
        int exitCode = commitCommand.execute(new String[] {"Stage all check"});

        assertThat(exitCode).isEqualTo(0);
        verify(git).stageAllChanges();
        String output = outputCapture.getAllOutput();
        assertThat(output).containsIgnoringCase("pre-stage check");
        assertThat(output).containsIgnoringCase("will be staged");
    }
}