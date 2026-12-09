package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.StandInAnswer;
import com.eonmux.cadetcoder.git.GitIntegration;
import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.security.ReadOnlyGuard;
import com.eonmux.cadetcoder.ui.InteractivePrompts;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import picocli.CommandLine.*;

import java.util.*;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.function.Supplier;

@Command (name = "commit", description = "Commit changes to git")
public class CommitCommand implements IterativeCommand, CommandRegistry.InterruptibleCommand, Callable<Integer> {

    @Parameters (index = "0..*", description = "Commit message")
    private String[] messageParts;

    private CommandRegistry.InterruptionContext interruptionContext;

    @Override
    public void setInterruptionContext(CommandRegistry.InterruptionContext context) {
        this.interruptionContext = context;
    }

    @Option (names = {"-a", "--all"}, description = "Automatically stage all modified files")
    private boolean stageAll;

    @Option (names = {"-n", "--no-verify"},
             description = "Request bypassing the soft pre-commit lint gate (e.g. TODO scan)")
    private boolean noVerify;

    /** One step of the commit dialogue, named by the context's {@code step} entry. */
    @FunctionalInterface
    private interface Step {
        StepResult run(String[] args, Map<String, Object> context, String llmResponse);
    }

    /** The model settings and permission modes the dialogue runs under. */
    private final ConversationSettings conversation;
    /** What {@code read-only} forbids, which includes a commit. */
    private final ReadOnlyGuard        readOnly;
    /** Puts the confirmation to whoever answers in the person's place, when the mode says to. */
    private final StandInAnswer        standIn;
    /** The repository the project lives in, opened on first use; empty when it cannot be. */
    private final Supplier<Optional<GitIntegration>> repository;

    private final CommitMessageDialogue messageDialogue;

    /**
     * @param conversation the model settings and permission modes the dialogue runs under
     * @param readOnly     what {@code read-only} forbids, which includes a commit
     * @param repository   the repository the project lives in, opened on first use; empty when
     *                     the working directory is not a repository that can be opened
     */
    public CommitCommand(ConversationSettings conversation, ReadOnlyGuard readOnly,
                         Supplier<Optional<GitIntegration>> repository) {
        this.conversation    = Objects.requireNonNull(conversation, "conversation");
        this.readOnly        = Objects.requireNonNull(readOnly, "readOnly");
        this.repository      = Objects.requireNonNull(repository, "repository");
        this.standIn         = conversation.standIn();
        this.messageDialogue = new CommitMessageDialogue(conversation.model().completions());
        this.steps           = steps();
    }

    private final Map<String, Step> steps;

    /** Each step of the dialogue, under the name the context gives it. */
    private Map<String, Step> steps() {
        return Map.ofEntries(
            Map.entry("initial", (args, context, answer) -> initial(args, context)),
            Map.entry("show_status", (args, context, answer) -> messageDialogue.showStatus(context)),
            Map.entry("suggest_message", (args, context, answer) -> messageDialogue.suggest(context, answer)),
            Map.entry("review_suggestion", (args, context, answer) ->
                    messageDialogue.review(context, answer, () -> executeStep(args, context, null))),
            Map.entry("edit_suggestion", (args, context, answer) ->
                    messageDialogue.take(context, answer, () -> executeStep(args, context, null))),
            Map.entry("get_message", (args, context, answer) ->
                    messageDialogue.take(context, answer, () -> executeStep(args, context, null))),
            Map.entry("check_staging", (args, context, answer) -> checkStaging(args, context)),
            Map.entry("ask_stage_all", this::askStageAll),
            Map.entry("confirm_commit", (args, context, answer) -> confirmCommit(context)),
            // Non-interactive mode answers its own confirmation, then takes the ordinary path.
            Map.entry("execute_commit_direct",
                      (args, context, answer) -> advanceTo("execute_commit", args, context, "yes")),
            Map.entry("execute_commit", (args, context, answer) -> executeCommit(context, answer)));
    }

    @Override
    public StepResult executeStep(String[] args, Map<String, Object> context, String llmResponse) {
        String step = (String) context.getOrDefault("step", "initial");

        Optional<GitIntegration> git = repository.get();
        if (git.isEmpty()) {
            return StepResult.failure("Error: Git is not available in this directory", context);
        }
        context.put("git", git.get());

        Step handler = steps.get(step);
        if (handler == null) {
            return StepResult.failure("Unknown step: " + step, context);
        }
        return handler.run(args, context, llmResponse);
    }

    private StepResult advanceTo(String step, String[] args, Map<String, Object> context, String llmResponse) {
        context.put("step", step);
        return executeStep(args, context, llmResponse);
    }

    private StepResult initial(String[] args, Map<String, Object> context) {
        context.put("status", "Ready to commit");

        // The fields are set when picocli parsed the invocation; the tokens when the shell passed it.
        CommitArguments parsed = CommitArguments.parse(args);
        context.put("stageAll", stageAll || parsed.stageAll());
        context.put("noVerify", noVerify || parsed.noVerify());

        if (parsed.messageParts().isEmpty()) {
            if (!InteractivePrompts.isOn()) {
                return StepResult.failure("Error: Please provide a commit message", context);
            }
            return advanceTo("show_status", args, context, null);
        }

        context.put("commitMessage", parsed.message());

        if (standIn.answersNow() || InteractivePrompts.isOn()) {
            // In auto mode during a model's work the confirmation is put, and the model answers it
            // in a request of its own.
            return advanceTo("confirm_commit", args, context, null);
        }
        announceUnconfirmedCommit();
        return advanceTo("execute_commit_direct", args, context, null);
    }

    /** Makes the autonomous (no-confirmation) path explicit instead of silently bypassing the gate. */
    private void announceUnconfirmedCommit() {
        DebugLogger.getInstance().info(
                "CommitCommand",
                "Non-interactive mode: committing without confirmation prompt");
        OutputFormatter.printInfo(
                "Non-interactive mode: proceeding with commit without confirmation.");
    }

    private StepResult checkStaging(String[] args, Map<String, Object> context) {
        boolean hasStageAll = (boolean) context.getOrDefault("stageAll", false);

        // In non-interactive mode, skip staging prompt
        if (!InteractivePrompts.isOn()) {
            return advanceTo("execute_commit_direct", args, context, null);
        }

        if (!hasStageAll) {
            context.put("step", "ask_stage_all");
            return StepResult.continuing("Checking for unstaged changes", context,
                    "Would you like to stage all modified files before committing? (yes/no)");
        }
        return advanceTo("confirm_commit", args, context, null);
    }

    private StepResult askStageAll(String[] args, Map<String, Object> context, String llmResponse) {
        if (llmResponse != null && llmResponse.toLowerCase().contains("yes")) {
            context.put("stageAll", true);
        }
        return advanceTo("confirm_commit", args, context, null);
    }

    private static StepResult confirmCommit(Map<String, Object> context) {
        String  message        = (String) context.get("commitMessage");
        boolean shouldStageAll = (boolean) context.getOrDefault("stageAll", false);

        OutputFormatter.printHeader("Commit Preview:");
        OutputFormatter.printInfo("Message: " + message);
        if (shouldStageAll) {
            OutputFormatter.printInfo("Will stage all modified files");
        }

        context.put("step", "execute_commit");
        return StepResult.continuing("", context,
                "Do you want to proceed with this commit? (yes/no)");
    }

    private static StepResult executeCommit(Map<String, Object> context, String llmResponse) {
        if (llmResponse == null || !llmResponse.toLowerCase().contains("yes")) {
            return StepResult.failure("Commit cancelled", context);
        }
        GitIntegration gitForCommit = (GitIntegration) context.get("git");
        String         commitMsg    = (String) context.get("commitMessage");
        boolean        doStageAll   = (boolean) context.getOrDefault("stageAll", false);
        boolean        doNoVerify   = (boolean) context.getOrDefault("noVerify", false);

        if (gitForCommit == null) {
            return StepResult.failure("Error: Git context lost", context);
        }
        if (commitMsg == null || commitMsg.trim().isEmpty()) {
            return StepResult.failure("Error: No commit message available", context);
        }
        return new CommitAttempt(gitForCommit, commitMsg, doStageAll, doNoVerify).run(context);
    }

    @Override
    public String getInitialPrompt(String[] args) {
        // In non-interactive mode, don't use initial prompt
        if (!InteractivePrompts.isOn()) {
            return null;
        }

        if (args.length == 0) {
            return "The user wants to commit changes but didn't provide a commit message. What should the commit message be?";
        }
        return null;
    }

    @Override
    public boolean supportsIterativeExecution(String[] args) {
        // Always support iterative execution for better interaction
        return true;
    }

    @Override
    public Integer call() {
        List<String> args = new ArrayList<>();
        if (messageParts != null) {
            Collections.addAll(args, messageParts);
        }
        if (noVerify) {
            args.add(0, "--no-verify");
        }
        if (stageAll) {
            args.add(0, "-a");
        }
        return execute(args.toArray(new String[0]));
    }

    @Override
    public int execute(String[] args) {
        if (readOnly.isEnabled()) {
            readOnly.refuse("commit");
            return 1;
        }

        // Use iterative executor for better multi-step handling
        IterativeExecutor executor = new IterativeExecutor(conversation);
        return executor.execute(this, args);
    }


    @Override
    public String getUsage() {
        // Advertise every flag the parser actually accepts.
        return "commit [-a|--all] [-n|--no-verify] \"<commit message>\"";
    }
}
