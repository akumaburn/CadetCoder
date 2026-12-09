package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.git.GitIntegration;
import com.eonmux.cadetcoder.git.PreCommitLint;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.eclipse.jgit.api.errors.JGitInternalException;
import org.eclipse.jgit.api.errors.NoHeadException;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class CommitAttemptTest {

    private final GitIntegration      git     = mock(GitIntegration.class);
    private final Map<String, Object> context = new HashMap<>();
    private       TestOutputCapture   output;

    @Before
    public void setUp() {
        output = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
    }

    @Test
    public void aRecordedCommitSucceedsAndShowsItsShortHash() throws Exception {
        when(git.commit("msg", PreCommitLint.RUN)).thenReturn(true);
        when(git.getLatestCommitHash()).thenReturn("0123456789abcdef");

        StepResult result = new CommitAttempt(git, "msg", false, false).run(context);

        assertThat(result.isComplete()).isTrue();
        assertThat(result.getOutput()).isEqualTo("Commit completed successfully");
        assertThat(output.getAllOutput()).contains("Changes committed successfully!", "Latest commit: 0123456");
    }

    @Test
    public void nothingStagedIsAFailureNotACommit() throws Exception {
        when(git.commit("msg", PreCommitLint.RUN)).thenReturn(false);

        StepResult result = new CommitAttempt(git, "msg", false, false).run(context);

        assertThat(result.getOutput()).isEqualTo("Nothing was staged, so nothing was committed");
        assertThat(output.getAllOutput()).doesNotContain("Changes committed successfully!");
    }

    @Test
    public void stageAllStagesBeforeCommitting() throws Exception {
        when(git.commit("msg", PreCommitLint.RUN)).thenReturn(true);

        new CommitAttempt(git, "msg", true, false).run(context);

        verify(git).stageAllChanges();
        assertThat(output.getAllOutput()).contains("Pre-stage check", "Staging all modified files...");
    }

    @Test
    public void aStagingFailureStopsTheCommit() throws Exception {
        doThrow(new NoHeadException("no HEAD")).when(git).stageAllChanges();

        StepResult result = new CommitAttempt(git, "msg", true, false).run(context);

        assertThat(result.getOutput()).isEqualTo("Failed to commit: no HEAD");
        verify(git, never()).commit(anyString(), any(PreCommitLint.class));
    }

    @Test
    public void aPreCommitRefusalPointsAtNoVerify() throws Exception {
        doThrow(new JGitInternalException("pre-commit lint failed")).when(git).commit("msg", PreCommitLint.RUN);

        StepResult result = new CommitAttempt(git, "msg", false, false).run(context);

        assertThat(result.getOutput())
                .isEqualTo("Failed to commit: pre-commit lint failed "
                           + "(use --no-verify to bypass the soft pre-commit lint)");
        assertThat(output.getAllOutput()).contains("Re-run with --no-verify");
    }

    @Test
    public void aPreCommitRefusalUnderNoVerifyOffersNoBypass() throws Exception {
        doThrow(new JGitInternalException("pre-commit lint failed")).when(git).commit("msg", PreCommitLint.SKIP);

        StepResult result = new CommitAttempt(git, "msg", false, true).run(context);

        assertThat(result.getOutput()).isEqualTo("Failed to commit: pre-commit lint failed");
    }

    @Test
    public void aGitFailureOfTheCommitIsReportedWithItsMessage() throws Exception {
        doThrow(new NoHeadException("repository has no HEAD")).when(git).commit("msg", PreCommitLint.RUN);

        StepResult result = new CommitAttempt(git, "msg", false, false).run(context);

        assertThat(result.getOutput()).isEqualTo("Failed to commit: repository has no HEAD");
    }

    @Test
    public void anUnreadableHashDoesNotUndoACommitThatHappened() throws Exception {
        when(git.commit("msg", PreCommitLint.RUN)).thenReturn(true);
        when(git.getLatestCommitHash()).thenThrow(new NoHeadException("no HEAD"));

        StepResult result = new CommitAttempt(git, "msg", false, false).run(context);

        assertThat(result.getOutput()).isEqualTo("Commit completed successfully");
        assertThat(output.getAllOutput()).doesNotContain("Latest commit:");
    }

    @Test
    public void noVerifyIsSaidBeforeTheCommit() throws Exception {
        when(git.commit("msg", PreCommitLint.SKIP)).thenReturn(true);

        new CommitAttempt(git, "msg", false, true).run(context);

        assertThat(output.getAllOutput()).contains("--no-verify requested");
    }
}
