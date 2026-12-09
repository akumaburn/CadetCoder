package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.PromptBuilder;
import com.eonmux.cadetcoder.ai.PromptSettings;
import com.eonmux.cadetcoder.ai.StandInAnswer;
import com.eonmux.cadetcoder.context.ContextFiles;
import com.eonmux.cadetcoder.logging.OperationOutcome;
import com.eonmux.cadetcoder.ui.InteractivePrompts;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.TextFiles;
import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;

/**
 * Edits project files from a request in words: the model is shown the files the request names and
 * the snippets a search returns, writes one fenced block per file, and the blocks are applied once
 * the change is approved.
 *
 * <p>The steps that draft the change are {@link EditDrafting}'s, and the ones that approve and
 * write it are {@link EditApproval}'s; this class takes the request and routes each step.</p>
 *
 * <p>Not thread-safe: the registry holds one instance, and each run is driven on one thread by
 * {@link IterativeExecutor}.</p>
 */
@Command (name = "edit", description = "Edit files with AI assistance")
public final class EditCommand extends LoggingCommandSupport implements IterativeCommand, CommandRegistry.InterruptibleCommand, Callable<Integer> {

    /** The context key for the files loaded into the prompt, by the name the prompt shows. */
    static final String LOADED_FILES = "loadedFiles";

    /** How many files a commit message names before it starts counting them instead. */
    private static final int SUMMARISED_FILES = 3;

    @Parameters (index = "0..*", description = "The edit request text")
    private String[] editRequestParts;

    /** The conversation the dialogue holds, and the rules the files are put to. */
    private final TaskSettings            settings;
    /** The model and context settings the edit prompt is built with. */
    private final PromptSettings          prompts;
    /** Commits the tree once an applied edit is written, when auto-commit is on. */
    private final AutoCommit              autoCommit;
    /** Answers whether to apply the edit in the person's place, when the mode says to. */
    private final StandInAnswer           standIn;

    private final EditDrafting drafting;

    private final EditApproval approval;

    /**
     * @param settings   the conversation the dialogue holds, and the rules the files are put to
     * @param prompts    the model and context settings the edit prompt is built with
     * @param autoCommit commits the tree once the change is written, when auto-commit is on
     * @param reads      the files the session has seen, which a file the model is shown whole or
     *                   a file written joins
     */
    public EditCommand(TaskSettings settings, PromptSettings prompts, AutoCommit autoCommit,
                       ReadBeforeEdit reads) {
        this.settings   = Objects.requireNonNull(settings, "settings");
        this.prompts    = Objects.requireNonNull(prompts, "prompts");
        this.autoCommit = Objects.requireNonNull(autoCommit, "autoCommit");
        this.drafting   = new EditDrafting(this, Objects.requireNonNull(reads, "reads"));
        this.approval   = new EditApproval(this, reads);
        this.standIn    = settings.conversation().standIn();
    }

    /** @return the conversation the dialogue holds, and the rules the files are put to */
    TaskSettings settings() {
        return settings;
    }

    /** @return the model and context settings the edit prompt is built with */
    PromptSettings prompts() {
        return prompts;
    }

    /** @return what commits the tree once the change is written, when auto-commit is on */
    AutoCommit autoCommit() {
        return autoCommit;
    }

    /** @return what answers whether to apply the edit in the person's place */
    StandInAnswer standIn() {
        return standIn;
    }

    private CommandRegistry.InterruptionContext interruptionContext;

    @Override
    public void setInterruptionContext(CommandRegistry.InterruptionContext context) {
        this.interruptionContext = context;
    }

    @Override
    public boolean shouldInterrupt() {
        return CommandRegistry.InterruptibleCommand.stopWasAsked(interruptionContext);
    }

    /**
     * Puts the whole project files this edit should see in front of the model.
     *
     * <h2>Why they are loaded whole</h2>
     *
     * <p>The rest of an edit's context is snippets the index returned for the request, and that is a
     * search over what is inside files rather than over what they are called -- so a file the user
     * named is not certain to be among them, and an edit to a file the model was never shown is a
     * guess. The same is true of a file the project has decided always matters, such as the document
     * its coding conventions live in: no search over the sentence the user typed will return it.
     * These are added as primary code files, ahead of the snippets, so that when the prompt is
     * trimmed to the token budget it is the search's guesses that go first.</p>
     *
     * <p>A file the builder already holds is not added a second time, so a later step can load the
     * files a reply names without repeating the ones the request named.</p>
     *
     * @param editRequest   what was asked for, or a reply that names files, in words
     * @param promptBuilder the prompt being assembled
     * @param projectRoot   the directory names resolve against
     * @return each file this call added, by the name the prompt shows it under
     */
    Map<String, Path> loadContextFiles(String editRequest, PromptBuilder promptBuilder,
                                       Path projectRoot) {
        Path              root   = projectRoot.toAbsolutePath().normalize();
        Map<String, Path> loaded = new LinkedHashMap<>();
        ContextFiles files = new ContextFiles(prompts.context(), settings.safeguards().rules());
        for (Path file : files.forRequest(editRequest, root)) {
            String name = root.relativize(file).toString();
            if (promptBuilder.hasCodeFile(name)) {
                continue;
            }
            logStep("Loading a file for context", name);
            try {
                String content = TextFiles.readText(file);
                promptBuilder.addCodeFile(name, content);
                loaded.put(name, file);
                logFileOperation("read", name, OperationOutcome.SUCCEEDED,
                                 String.format("Loaded %d characters", content.length()));
            } catch (IOException e) {
                logFileOperation("read", name, OperationOutcome.FAILED, e.getMessage());
                OutputFormatter.printWarning("Failed to load " + name + ": " + e.getMessage());
            }
        }
        return loaded;
    }

    @Override
    public StepResult executeStep(String[] args, Map<String, Object> context, String llmResponse) {
        String step = (String) context.getOrDefault("step", "initial");
        switch (step) {
            case "initial":
                return takeRequest(args, context);
            case "get_edit_request":
                return takeAskedRequest(args, context, llmResponse);
            case "prepare_edit":
                return drafting.prepare(args, context);
            case "identify_files":
                return drafting.takeNamedFiles(args, context, llmResponse);
            case "generate_changes":
                return drafting.generate(context);
            case "preview_changes":
                return approval.readConsent(args, context, llmResponse);
            case "modify_edit":
                return modifyRequest(args, context, llmResponse);
            case "apply_changes":
                return approval.apply(context);
            default:
                return StepResult.failure("Unknown step: " + step, context);
        }
    }

    /**
     * Moves the run to {@code step} and takes it at once, with no answer to give it.
     *
     * @param step    the step to take
     * @param args    the command's arguments
     * @param context the run's context
     * @return that step's result
     */
    StepResult continueAt(String step, String[] args, Map<String, Object> context) {
        context.put("step", step);
        return executeStep(args, context, null);
    }

    private StepResult takeRequest(String[] args, Map<String, Object> context) {
        String[] requestParts = requestParts(args);
        if (requestParts.length == 0) {
            context.put("step", "get_edit_request");
            return StepResult.continuing("No edit request provided", context,
                    "What would you like me to edit? Please describe the changes you want to make.");
        }
        context.put("editRequest", String.join(" ", requestParts));
        return continueAt("prepare_edit", args, context);
    }

    private StepResult takeAskedRequest(String[] args, Map<String, Object> context,
                                        String llmResponse) {
        if (hasText(llmResponse)) {
            context.put("editRequest", llmResponse.trim());
            return continueAt("prepare_edit", args, context);
        }
        if (!InteractivePrompts.isOn()) {
            return StepResult.failure("Error: No edit request provided, edit cancelled", context);
        }
        return StepResult.failure("No edit request provided, edit cancelled", context);
    }

    private StepResult modifyRequest(String[] args, Map<String, Object> context, String llmResponse) {
        if (!hasText(llmResponse)) {
            return StepResult.success("No modifications provided", context);
        }
        String originalRequest = (String) context.get("editRequest");
        context.put("editRequest", originalRequest + " (Modified: " + llmResponse + ")");
        return continueAt("generate_changes", args, context);
    }

    @Override
    public String getInitialPrompt(String[] args) {
        // In non-interactive mode, don't use initial prompt
        if (!InteractivePrompts.isOn()) {
            return null;
        }
        if (requestParts(args).length == 0) {
            return "The user wants to edit something but didn't specify what. What should we edit?";
        }
        return null;
    }

    /**
     * No executor-level announcement: this command prints its own opening header, and two frames for
     * one run is one too many.
     */
    @Override
    public String getRunTitle(String[] args) {
        return null;
    }

    @Override
    public boolean supportsIterativeExecution(String[] args) {
        return true;
    }

    /** The request's words: the arguments given, else the ones picocli bound, else none. */
    private String[] requestParts(String[] args) {
        if (args != null && args.length > 0) {
            return args;
        }
        return editRequestParts != null ? editRequestParts.clone() : new String[0];
    }

    private static boolean hasText(String reply) {
        return reply != null && !reply.trim().isEmpty();
    }

    /**
     * What the auto-commit says was done.
     *
     * <h2>Why this names the files</h2>
     *
     * <p>It is the only thing substituted into the user's configured
     * {@code git.commitMessageTemplate}, so a constant here would make the history this tool writes
     * on the user's behalf say the same nothing on every line of {@code git log}: a commit message
     * is the one part of a change that cannot be recovered by reading the code.</p>
     *
     * <p>Bounded, because a single reply can rewrite a great many files and a commit subject that
     * runs to thousands of characters is unreadable in every tool that shows one.</p>
     *
     * @param changedFiles the files that were actually written
     * @return a summary naming them, or how many there were when they will not fit
     */
    static String changeSummaryOf(List<String> changedFiles) {
        if (changedFiles == null || changedFiles.isEmpty()) {
            // Not reached from the auto-commit, which does not run when nothing was written, but
            // the template still has to render into something if it ever is.
            return "no files changed";
        }
        if (changedFiles.size() == 1) {
            return "updated " + changedFiles.get(0);
        }
        if (changedFiles.size() <= SUMMARISED_FILES) {
            return "updated " + String.join(", ", changedFiles);
        }
        List<String> named = changedFiles.subList(0, SUMMARISED_FILES);
        return "updated " + String.join(", ", named)
               + " and " + (changedFiles.size() - SUMMARISED_FILES) + " more";
    }

    @Override
    public Integer call() throws Exception {
        return execute(editRequestParts);
    }

    @Override
    public int execute(String[] args) {
        startCommandLogging("edit", args);
        logStep("Initializing iterative edit execution");
        IterativeExecutor executor = new IterativeExecutor(settings.conversation());
        logStep("Starting iterative execution for file editing");
        int result = executor.execute(this, args);
        completeCommandLogging(result);
        return result;
    }

    @Override
    public String getUsage() {
        return "edit \"<edit request>\"";
    }
}
