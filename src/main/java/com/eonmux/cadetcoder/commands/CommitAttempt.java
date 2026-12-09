package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.git.GitIntegration;
import com.eonmux.cadetcoder.git.PreCommitLint;
import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.api.errors.JGitInternalException;

import java.util.Locale;
import java.util.Map;

/**
 * One confirmed commit: stage everything if asked, commit, and report what happened.
 *
 * <p>The person has already said yes by the time this runs; it only carries the commit out and
 * turns each way it can fail into the step result the dialogue ends with. Immutable.</p>
 *
 * @param git      the repository to commit to
 * @param message  the commit message, not blank
 * @param stageAll whether to stage every new and changed file first
 * @param noVerify whether the soft pre-commit lint is to be skipped
 */
record CommitAttempt(GitIntegration git, String message, boolean stageAll, boolean noVerify) {

    /**
     * Carries the commit out.
     *
     * @param context the dialogue's context, handed back in the result
     * @return a terminal step result: success when a commit was recorded, failure otherwise
     */
    StepResult run(Map<String, Object> context) {
        try {
            stageIfAsked();
        } catch (GitAPIException | JGitInternalException e) {
            return StepResult.failure("Failed to commit: " + e.getMessage(), context);
        }
        announceNoVerify();

        OutputFormatter.printInfo("Attempting to create commit: " + message);
        try {
            // A commit that records nothing is not a commit that happened. Reported as the failure
            // it is, so a run does not continue believing its work was preserved by an entry that
            // preserves nothing.
            if (!git.commit(message, noVerify ? PreCommitLint.SKIP : PreCommitLint.RUN)) {
                return StepResult.failure("Nothing was staged, so nothing was committed", context);
            }
        } catch (JGitInternalException commitEx) {
            return commitFailure(commitEx, context);
        } catch (GitAPIException commitEx) {
            return StepResult.failure("Failed to commit: " + commitEx.getMessage(), context);
        }

        OutputFormatter.printSuccess("Changes committed successfully!");
        showLatestCommit();
        return StepResult.success("Commit completed successfully", context);
    }

    private void stageIfAsked() throws GitAPIException {
        if (!stageAll) {
            return;
        }
        // Surface what stage-all will touch and warn (but never block) on secret-looking or
        // oversized files before staging everything.
        PreStageCheck.surface(git);
        OutputFormatter.printInfo("Staging all modified files...");
        git.stageAllChanges();
    }

    private void announceNoVerify() {
        if (!noVerify) {
            return;
        }
        DebugLogger.getInstance().info(
                "CommitCommand",
                "Commit requested with --no-verify; soft pre-commit lint should be skipped");
        OutputFormatter.printInfo(
                "--no-verify requested: skipping soft pre-commit lint where supported.");
    }

    /**
     * Shows the new commit's short hash. A failure reading the hash must not invalidate the commit
     * that was already created, so it is logged and the commit still reports success.
     */
    private void showLatestCommit() {
        try {
            String latestCommit = git.getLatestCommitHash();
            if (latestCommit != null && latestCommit.length() >= 7) {
                OutputFormatter.printInfo("Latest commit: " + latestCommit.substring(0, 7));
            }
        } catch (GitAPIException | JGitInternalException hashEx) {
            DebugLogger.getInstance().error(
                    "CommitCommand", "Could not read latest commit hash", hashEx);
        }
    }

    /**
     * Maps a commit failure to a user-friendly message. When the soft pre-commit lint aborts the
     * commit and --no-verify was not requested, point the user at the bypass flag instead of leaking
     * a raw exception. Never swallows the error: it is always surfaced as a failure StepResult.
     *
     * @param commitEx the exception raised by {@link GitIntegration#commit(String, boolean)}
     * @param context  the iterative context to propagate
     * @return a terminal failure StepResult describing the problem
     */
    private StepResult commitFailure(RuntimeException commitEx, Map<String, Object> context) {
        String reason = commitEx.getMessage() == null ? commitEx.toString() : commitEx.getMessage();
        DebugLogger.getInstance().error("CommitCommand", "Commit failed: " + reason, commitEx);

        boolean preCommitGate = reason.toLowerCase(Locale.ROOT).contains("pre-commit");
        if (preCommitGate && !noVerify) {
            OutputFormatter.printWarning(
                    "Commit blocked by a pre-commit validation. Re-run with --no-verify to bypass the "
                    + "soft lint if this is intentional.");
            return StepResult.failure(
                    "Failed to commit: " + reason + " (use --no-verify to bypass the soft pre-commit lint)",
                    context);
        }
        return StepResult.failure("Failed to commit: " + reason, context);
    }
}
