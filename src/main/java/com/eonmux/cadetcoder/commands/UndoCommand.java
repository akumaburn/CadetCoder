package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.git.GitIntegration;
import com.eonmux.cadetcoder.logging.SecurityOutcome;
import com.eonmux.cadetcoder.logging.SessionLogger;
import com.eonmux.cadetcoder.security.ReadOnlyGuard;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.InteractivePrompts;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.OutputRouter;
import com.eonmux.cadetcoder.util.ExitCode;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.api.errors.JGitInternalException;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.function.Supplier;

/**
 * Hard-resets the repository: discards every uncommitted change, or drops the last commit.
 *
 * <p>An instance is not thread-safe, which is why {@link #execute(String[])} runs each invocation
 * on an instance of its own. The registered instance keeps no state between invocations, so every
 * thread that runs an {@code undo} may share it.</p>
 */
@Command (name = "undo", description = "Undo the last commit or discard all uncommitted changes")
public final class UndoCommand implements CommandRegistry.Command, Callable<Integer> {

    private static final Set<String> COMMIT_FLAGS = Set.of("-c", "--commit");
    private static final Set<String> EDIT_FLAGS   = Set.of("-e", "--edit");
    private static final Set<String> FORCE_FLAGS  = Set.of("-f", "--force");

    @Option (names = {"-c", "--commit"},
             description = "Undo the last commit (hard reset to the previous commit)")
    private boolean undoCommit;

    @Option (names = {"-e", "--edit"},
             description = "Discard ALL uncommitted changes (hard reset to HEAD)")
    private boolean undoEdit;

    @Option (names = {"-f", "--force"},
             description = "Skip the confirmation prompt; required in non-interactive contexts")
    private boolean force;

    /** What {@code read-only} forbids, which includes a undo. */
    private final ReadOnlyGuard                      readOnly;
    /** The repository the project lives in, opened on first use; empty when it cannot be. */
    private final Supplier<Optional<GitIntegration>> repository;

    /**
     * @param readOnly   what {@code read-only} forbids, which includes a undo
     * @param repository the repository the project lives in, opened on first use; empty when the
     *                   working directory is not a repository that can be opened
     */
    public UndoCommand(ReadOnlyGuard readOnly, Supplier<Optional<GitIntegration>> repository) {
        this.readOnly   = Objects.requireNonNull(readOnly, "readOnly");
        this.repository = Objects.requireNonNull(repository, "repository");
    }

    @Override
    public Integer call() {
        // The fields picocli filled in are forwarded as arguments, so execute() runs them on an
        // instance of its own like every other invocation.
        List<String> forwarded = new ArrayList<>();
        if (undoCommit) {
            forwarded.add("--commit");
        }
        if (undoEdit) {
            forwarded.add("--edit");
        }
        if (force) {
            forwarded.add("--force");
        }
        return execute(forwarded.toArray(new String[0]));
    }

    /**
     * The tokens in {@code args} that are not flags this command knows.
     *
     * <p>Separate from {@link #execute(String[])} so the guard can be checked without discarding the
     * working tree, which is what reaching it through the command itself would do.</p>
     *
     * @param args the invocation's arguments
     * @return the stray positionals, empty when the invocation is clean
     */
    static List<String> strayPositionals(String[] args) {
        List<String> stray = new ArrayList<>();
        if (args == null) {
            return stray;
        }
        for (String arg : args) {
            if (arg != null && !isKnownFlag(arg)) {
                stray.add(arg);
            }
        }
        return stray;
    }

    private static boolean isKnownFlag(String arg) {
        return COMMIT_FLAGS.contains(arg) || EDIT_FLAGS.contains(arg) || FORCE_FLAGS.contains(arg);
    }

    /**
     * Runs one {@code undo}, on an instance that has never run one before.
     *
     * <p>The registry builds a single {@code UndoCommand} and hands it every {@code undo} for the
     * life of the session. What one invocation typed must not still be set for the next: a prior
     * {@code undo --commit} would otherwise make a later plain {@code undo} hard-reset HEAD~1, and
     * a prior {@code --force} would take the confirmation away from it. A fresh instance starts from
     * the defaults the declarations make, so nothing restates them by hand.</p>
     *
     * @param args the argument vector
     * @return the exit code
     */
    @Override
    public int execute(String[] args) {
        return new UndoCommand(readOnly, repository).executeOnce(args);
    }

    private int executeOnce(String[] args) {
        // Before anything is parsed: both forms of undo are hard resets, and a hard reset is the
        // most destructive write this tool can make.
        if (readOnly.isEnabled()) {
            readOnly.refuse("undo");
            return 1;
        }
        List<String> unexpected = strayPositionals(args);
        takeFlags(args);
        ignoreAModelsForce();
        if (!unexpected.isEmpty()) {
            return refuseStrayWords(unexpected);
        }
        return resetAsAsked();
    }

    private void takeFlags(String[] args) {
        for (String arg : args) {
            if (arg == null) {
                continue;
            }
            undoCommit |= COMMIT_FLAGS.contains(arg);
            undoEdit   |= EDIT_FLAGS.contains(arg);
            force      |= FORCE_FLAGS.contains(arg);
        }
    }

    /**
     * Drops a {@code --force} a model wrote.
     *
     * <p>Both forms of undo are hard resets, so a model's {@code --force} would discard the user's
     * work without asking them. The reset is confirmed or refused as usual instead.</p>
     */
    private void ignoreAModelsForce() {
        if (!force || ModelDispatch.forceCounts()) {
            return;
        }
        force = false;
        SessionLogger.getInstance().logSecurityEvent(
                "FORCE_IGNORED", "Ignoring --force on an undo a model asked for", SecurityOutcome.BLOCKED);
        OutputFormatter.printWarning("Ignoring --force from within a model run: only the user "
                + "can skip the confirmation of a hard reset.");
    }

    /**
     * Refuses an invocation that carries positional words.
     *
     * <p>This command takes no positional arguments, and with no flag it discards the entire working
     * tree. Ignoring stray words while doing something that destructive is the worst possible
     * combination: {@code cadet undo the last thing I did} would throw away every uncommitted change
     * and never mention the words it ignored.</p>
     */
    private int refuseStrayWords(List<String> unexpected) {
        OutputFormatter.printError(
                "undo takes no positional arguments, but got: " + String.join(" ", unexpected));
        OutputFormatter.printInfo("Usage:");
        OutputFormatter.printInfo("  " + CommandUsage.render(getUsage()));
        OutputFormatter.printInfo("To ask the AI instead, put your request in quotes: "
                + "cadet chat \"undo " + String.join(" ", unexpected) + "\"");
        return 1;
    }

    private int resetAsAsked() {
        try {
            Optional<GitIntegration> git = repository.get();
            if (git.isEmpty()) {
                OutputFormatter.printError("Git is not available in this directory");
                return 1;
            }
            return resetAsAsked(git.get());
        } catch (GitAPIException | JGitInternalException e) {
            OutputFormatter.printError("Failed to undo: " + e.getMessage());
            return 1;
        }
    }

    private int resetAsAsked(GitIntegration git) throws GitAPIException {
        // With no flag at all, undo discards the working tree.
        boolean discardWorkingTree = undoEdit || !undoCommit;
        if (undoCommit) {
            int commitResult = undoLastCommit(git);
            if (commitResult != 0) {
                return commitResult;
            }
        }
        return discardWorkingTree ? discardUncommittedChanges(git) : 0;
    }

    /**
     * Hard-resets HEAD to the previous commit (HEAD~1) after a destructive-action guard.
     *
     * @return 0 on success, non-zero (and a printed error) when the reset was refused or failed
     * @throws GitAPIException when the history cannot be read
     */
    private int undoLastCommit(GitIntegration git) throws GitAPIException {
        OutputFormatter.printInfo("Undoing last commit...");

        // The latest commit hash is only a presence check; the reset itself targets HEAD~1.
        String latestCommit = git.getLatestCommitHash();
        if (latestCommit == null) {
            OutputFormatter.printError("No previous commit found.");
            return 1;
        }

        OutputFormatter.printWarning("This will perform a hard reset and lose uncommitted changes!");
        Integer notProceeding = reasonNotToProceed(
                "Undo the last commit (hard reset to the previous commit)?");
        return notProceeding != null ? notProceeding : resetToPreviousCommit(git);
    }

    private static int resetToPreviousCommit(GitIntegration git) {
        // With a single commit there is no HEAD~1 parent, so the reset cannot resolve the ref.
        // That case is reported as itself rather than as a generic failure.
        try {
            git.undo("HEAD~1");
        } catch (GitAPIException | JGitInternalException resetEx) {
            OutputFormatter.printError(
                    "Cannot undo the last commit: the repository has only one commit, so there is "
                    + "no previous commit to reset to.");
            return 1;
        }
        OutputFormatter.printSuccess("Reset to previous commit.");
        return 0;
    }

    /**
     * Discards ALL uncommitted changes via a hard reset to HEAD after a destructive-action guard.
     *
     * @return 0 on success or when there was nothing to undo, non-zero when the reset failed
     */
    private int discardUncommittedChanges(GitIntegration git) {
        OutputFormatter.printInfo("Discarding uncommitted changes...");
        OutputFormatter.printWarning("This will discard all uncommitted changes!");

        Integer notProceeding =
                reasonNotToProceed("Discard ALL uncommitted changes (hard reset to HEAD)?");
        if (notProceeding != null) {
            return notProceeding;
        }

        try {
            git.undo("HEAD");
            OutputFormatter.printSuccess("Uncommitted changes discarded.");
            return 0;
        } catch (GitAPIException | JGitInternalException e) {
            String msg = e.getMessage();
            boolean isNoChanges = msg != null && msg.toLowerCase().contains("nothing");
            if (isNoChanges) {
                OutputFormatter.printWarning("No changes to undo or operation failed: " + msg);
                return 0;
            }
            OutputFormatter.printError("No changes to undo or operation failed: " + msg);
            return 1;
        }
    }

    /**
     * Destructive-action guard mirroring the CommitCommand confirmation flow.
     *
     * <p>{@code --force} bypasses the prompt in any context. In a non-interactive context
     * (system property {@code cadet.interactive=false}) a hard reset is refused unless
     * {@code --force} was supplied, so a destructive reset never runs unattended. In an
     * interactive context the user is prompted to confirm.
     *
     * <h2>Why the two refusals are not the same answer</h2>
     *
     * <p>Told no by a person, nothing is wrong: they were asked and they declined, which is the same
     * ending as stopping a command part-way. Told no by the absence of {@code --force}, the
     * invocation itself is at fault and its author has to change it. Reported with one code they were
     * indistinguishable, and the only one a script can act on is the second.</p>
     *
     * @param prompt the confirmation question to show in interactive mode
     * @return {@code null} if the destructive action may proceed, otherwise the code to report
     */
    private Integer reasonNotToProceed(String prompt) {
        if (force) {
            return null;
        }

        boolean isInteractive = InteractivePrompts.isOn();
        if (!isInteractive) {
            // A model is not told to add --force, because its --force is ignored.
            OutputFormatter.printError(
                    "Refusing to perform a destructive hard reset in a non-interactive context. "
                    + (ModelDispatch.isModelDriven()
                       ? "Only the user can confirm it."
                       : "Re-run with --force to proceed."));
            return ExitCode.FAILED;
        }

        if (!OutputRouter.getInstance().getConfirmation(prompt)) {
            OutputFormatter.printInfo("Undo cancelled.");
            return ExitCode.INTERRUPTED;
        }
        return null;
    }

    @Override
    public String getUsage() {
        // The default is stated explicitly: with no flag this DISCARDS all uncommitted changes.
        return "undo [-c|--commit] [-e|--edit] [-f|--force]\n"
             + "  -e, --edit    (DEFAULT) discard ALL uncommitted working-tree changes\n"
             + "  -c, --commit  undo the last commit\n"
             + "  -f, --force   skip the confirmation prompt (required when non-interactive)";
    }
}
