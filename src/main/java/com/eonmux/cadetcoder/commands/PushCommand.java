package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.git.GitIntegration;
import com.eonmux.cadetcoder.logging.OperationOutcome;
import com.eonmux.cadetcoder.logging.ProtocolCall;
import com.eonmux.cadetcoder.logging.SecurityOutcome;
import com.eonmux.cadetcoder.security.ReadOnlyGuard;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.api.errors.JGitInternalException;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.function.Supplier;

@Command (name = "push", description = "Push commits to the remote")
public class PushCommand extends LoggingCommandSupport implements CommandRegistry.Command, Callable<Integer> {

    /** A push to the tracked remote, as the log names it. */
    private static final ProtocolCall PUSH = new ProtocolCall("Git", "origin", "push");

    @Option (names = {"-f", "--force"}, description = "Force push (use with caution)")
    private boolean force;

    @Option (names = {"-u", "--set-upstream"}, description = "Set upstream branch")
    private boolean setUpstream;

    @Option (names = {"-b", "--branch"}, description = "Branch to push to")
    private String branch;

    /** What {@code read-only} forbids, which includes a push. */
    private final ReadOnlyGuard                      readOnly;
    /** The repository the project lives in, opened on first use; empty when it cannot be. */
    private final Supplier<Optional<GitIntegration>> repository;

    /**
     * @param readOnly   what {@code read-only} forbids, which includes a push
     * @param repository the repository the project lives in, opened on first use; empty when the
     *                   working directory is not a repository that can be opened
     */
    public PushCommand(ReadOnlyGuard readOnly, Supplier<Optional<GitIntegration>> repository) {
        this.readOnly   = Objects.requireNonNull(readOnly, "readOnly");
        this.repository = Objects.requireNonNull(repository, "repository");
    }

    @Override
    public Integer call() {
        // Forward the picocli-populated option fields through args so execute() parses its state
        // solely from the current invocation (preventing singleton field leaks). Only the options
        // that were actually provided are named, so unset options are not logged as empty strings.
        String[] forwarded = new PushRequest(force, setUpstream, branch).arguments();
        startCommandLogging("push", forwarded);
        int result = 1;
        try {
            result = execute(forwarded);
            return result;
        } finally {
            completeCommandLogging(result);
        }
    }

    /**
     * The tokens in {@code args} that are neither a flag this command knows nor a flag's value.
     *
     * <p>Separate from {@link #execute(String[])} so the guard can be checked without performing the
     * push. Reachable only by running the command, asserting that a VALID invocation passes the
     * guard would require a real push to the tracked remote — from a unit test, over the network,
     * on every run of the suite.</p>
     *
     * @param args the invocation's arguments
     * @return the stray positionals, empty when the invocation is clean
     */
    static List<String> strayPositionals(String[] args) {
        return PushRequest.strayPositionals(args);
    }

    /**
     * Runs one {@code push}, on an instance that has never run one before.
     *
     * <p>The registry builds a single {@code PushCommand} and hands it every {@code push} for the
     * life of the session. The options are read from {@code args} alone, and a fresh instance keeps
     * the logging context of an earlier push from carrying over into this one.</p>
     *
     * @param args the argument vector
     * @return the exit code
     */
    @Override
    public int execute(String[] args) {
        return new PushCommand(readOnly, repository).executeOnce(args);
    }

    private int executeOnce(String[] args) {
        if (readOnly.isEnabled()) {
            readOnly.refuse("push");
            return 1;
        }

        // The interactive shell calls execute(args) directly, without picocli populating the
        // fields, so the -f/--force, -u/--set-upstream and -b/--branch tokens are parsed here or
        // they are silently dropped.
        List<String> unexpected = strayPositionals(args);
        PushRequest  request    = PushRequest.parse(args);

        // This command takes no positional arguments and pushes to the tracked upstream with no
        // confirmation of any kind. Ignoring stray words silently meant `cadet push to origin`
        // performed a real push while discarding "to origin" -- including the possibility that the
        // user believed they had targeted a specific remote. Refuse instead.
        if (!unexpected.isEmpty()) {
            refuseStrayWords(unexpected);
            return 1;
        }
        return push(request);
    }

    private void refuseStrayWords(List<String> unexpected) {
        OutputFormatter.printError(
                "push takes no positional arguments, but got: " + String.join(" ", unexpected));
        OutputFormatter.printInfo("Usage:");
        OutputFormatter.printInfo("  " + CommandUsage.render(getUsage()));
        OutputFormatter.printInfo("To ask the AI instead, put your request in quotes: "
                + "cadet chat \"push " + String.join(" ", unexpected) + "\"");
    }

    private int push(PushRequest request) {
        Optional<GitIntegration> git = repository.get();

        if (git.isEmpty()) {
            logErrorQuietly("Git availability", "Git is not available in this directory");
            OutputFormatter.printError("Git is not available in this directory");
            return 1;
        }

        logStep("Git integration", "Git is available for push operation");
        return pushWith(git.get(), request);
    }

    private int pushWith(GitIntegration git, PushRequest request) {
        if (request.force()) {
            Integer refused = reasonNotToForce(request.branch());
            if (refused != null) {
                return refused;
            }
        }

        addContext("force", request.force());
        addContext("setUpstream", request.setUpstream());
        addContext("targetBranch", request.branch());

        // Said once every reason to refuse has been ruled out. Said before them, a push this
        // build cannot do -- forced, upstream-setting, or to a named branch -- announced itself
        // and then explained that it was never going to happen, which reads as a push that
        // failed part way rather than one that was refused outright.
        OutputFormatter.printInfo("Pushing to remote repository...");

        try {
            return pushTo(git, request);
        } catch (GitAPIException | JGitInternalException e) {
            return reportPushFailure(e);
        }
    }

    private int pushTo(GitIntegration git, PushRequest request) throws GitAPIException {
        long startTime = System.currentTimeMillis();
        logStep("Git push start", "Executing push to remote repository");

        List<String> refused = git.push(request.options());

        long pushDuration = System.currentTimeMillis() - startTime;

        // A ref the remote would not take is the ordinary way a push fails, and it arrives as a
        // status rather than as an exception. Reported here as the failure it is: the remote has
        // none of these commits, and saying otherwise sends the user away believing their work
        // is safe somewhere it is not.
        if (!refused.isEmpty()) {
            reportRefusal(refused, pushDuration);
            return 1;
        }
        reportSuccess(git, pushDuration);
        return 0;
    }

    private void reportSuccess(GitIntegration git, long pushDuration) throws GitAPIException {
        logProtocolOperation(PUSH, OperationOutcome.SUCCEEDED, pushDuration);
        logStep("Push completed", "Successfully pushed to remote repository");

        OutputFormatter.printSuccess("Successfully pushed to remote repository!");

        String latestCommit = git.getLatestCommitHash();
        if (latestCommit != null) {
            addContext("latestCommit", latestCommit);
            OutputFormatter.printInfo("Latest commit pushed: " + latestCommit.substring(0, 7));
        }
    }

    private void reportRefusal(List<String> refused, long pushDuration) {
        logProtocolOperation(PUSH, OperationOutcome.FAILED, pushDuration);
        logStep("Push rejected", "The remote refused: " + String.join("; ", refused));
        OutputFormatter.printError("The remote refused the push:");
        for (String refusal : refused) {
            OutputFormatter.printError("  " + refusal);
        }
        OutputFormatter.printInfo(
                "Hint: pull and merge the remote's commits, then push again.");
    }

    private int reportPushFailure(Exception e) {
        logErrorQuietly("Git push", "Push operation failed: " + e.getMessage(), e);
        logProtocolOperation(PUSH, OperationOutcome.FAILED, 0);

        String msg = e.getMessage();
        OutputFormatter.printError("Failed to push: " + msg);
        if (msg != null && msg.contains("rejected")) {
            logStep("Push rejected", "Remote rejected the push, may need to pull first");
            OutputFormatter.printInfo(
                    "Hint: The push was rejected. You may need to pull changes first or use --force (with caution).");
        }
        return 1;
    }

    /**
     * Asks the person before a force push, and says why not when the push is not to happen.
     *
     * <p>A force push discards commits on the remote that may exist nowhere else, so the person
     * confirms every one, whether they or a model typed {@code -f}. The question goes to the
     * person even when {@code security.commandApproval} is {@code auto}: a model that could answer
     * it could force a push on its own word. With nobody to ask, as in a script or a worker, the
     * push is refused.</p>
     *
     * @param branch the branch being pushed, or {@code null} for the current one
     * @return the exit code to stop with, or {@code null} when the person said yes
     */
    private Integer reasonNotToForce(String branch) {
        logWarning("Force push", "Forced push requested");
        boolean confirmed = com.eonmux.cadetcoder.ai.CommandApproval.askThePerson(
                "Forcing overwrites the remote's history with this branch's, and discards any "
                + "commits on the remote that are not here.",
                "push --force" + (branch != null ? " --branch " + branch : ""),
                "Force this push?");
        if (confirmed) {
            logSecurityEvent("FORCE_CONFIRMED", "The person confirmed a force push", SecurityOutcome.ALLOWED);
            return null;
        }
        if (!com.eonmux.cadetcoder.ai.CommandApproval.aPersonCanBeAsked()) {
            logSecurityEvent("FORCE_REFUSED", "Nobody could be asked to confirm a force push", SecurityOutcome.BLOCKED);
            OutputFormatter.printError("Refusing to force the push: nobody can be asked to confirm "
                    + "it. Only the user can force a push, from a terminal.");
            return 1;
        }
        logSecurityEvent("FORCE_REFUSED", "The person declined a force push", SecurityOutcome.BLOCKED);
        OutputFormatter.printInfo("Push cancelled.");
        return com.eonmux.cadetcoder.util.ExitCode.INTERRUPTED;
    }

    @Override
    public String getUsage() {
        return "push [-b|--branch <branch>] [-u|--set-upstream] [-f|--force]\n"
               + "  -b, --branch <branch>  push this branch instead of the current one\n"
               + "  -u, --set-upstream     record the pushed branch as this branch's upstream\n"
               + "  -f, --force            overwrite the remote's history, once you confirm it";
    }
}