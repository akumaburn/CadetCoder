package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.CompletionService;
import com.eonmux.cadetcoder.ai.StandInAnswer;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.net.LLMException;
import com.eonmux.cadetcoder.prompts.TemplatePromptBuilder;
import com.eonmux.cadetcoder.ui.InteractivePrompts;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.TextFiles;
import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;

import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

@Command (name = "refactor", description = "Refactor code with AI assistance")
public class RefactorCommand implements IterativeCommand, CommandRegistry.InterruptibleCommand {

    @Parameters (index = "0", description = "The file path to refactor")
    private String filePath;

    @Parameters (index = "1..*", description = "Optional refactoring instructions")
    private String[] refactorInstructions;

    private CommandRegistry.InterruptionContext interruptionContext;

    /** One step of the refactor dialogue, named by the context's {@code step} entry. */
    @FunctionalInterface
    private interface Step {
        StepResult run(String[] args, Map<String, Object> context, String llmResponse);
    }

    /** The conversation the dialogue holds, and the rules the file is put to. */
    private final TaskSettings       settings;
    /** Puts a file the rules hold to the person, or to whoever answers in their place. */
    private final StandInAnswer      standIn;
    private final RefactorFileChoice fileChoice;
    private final Map<String, Step>  steps;

    /** @param settings the conversation the dialogue holds, and the rules the file is put to */
    public RefactorCommand(TaskSettings settings) {
        this.settings   = Objects.requireNonNull(settings, "settings");
        this.standIn    = settings.conversation().standIn();
        this.fileChoice = new RefactorFileChoice(settings.treeWalk());
        this.steps      = steps();
    }

    /** Each step of the dialogue, under the name the context gives it. */
    private Map<String, Step> steps() {
        return Map.ofEntries(
            Map.entry("initial", (args, context, answer) ->
                    fileChoice.start(args, context, () -> executeStep(args, context, null))),
            Map.entry("get_file", (args, context, answer) -> fileChoice.fromAnswer(answer, context)),
            Map.entry("search_file", (args, context, answer) ->
                    fileChoice.search(answer, context, () -> executeStep(args, context, null))),
            Map.entry("select_file", (args, context, answer) ->
                    fileChoice.select(answer, context, () -> executeStep(args, context, null))),
            Map.entry("get_instructions", this::takeInstructions),
            Map.entry("read_file", (args, context, answer) -> readFile(args, context)),
            Map.entry("generate_refactoring", (args, context, answer) -> generateRefactoring(context)),
            Map.entry("preview_refactoring", this::previewRefactoring),
            Map.entry("modify_refactoring", this::modifyRefactoring),
            Map.entry("apply_refactoring", (args, context, answer) -> applyRefactoring(context)));
    }

    @Override
    public void setInterruptionContext(CommandRegistry.InterruptionContext context) {
        this.interruptionContext = context;
    }

    @Override
    public int execute(String[] args) {
        // Refactoring rewrites the file in place, so it is a write like any other.
        if (settings.safeguards().readOnly().isEnabled()) {
            settings.safeguards().readOnly().refuse("refactor");
            return 1;
        }

        // Use iterative executor for better multi-step handling
        IterativeExecutor executor = new IterativeExecutor(settings.conversation());
        return executor.execute(this, args);
    }


    @Override
    public String getUsage() {
        return "refactor <filepath> [instructions]";
    }

    @Override
    public StepResult executeStep(String[] args, Map<String, Object> context, String llmResponse) {
        String step    = (String) context.getOrDefault("step", "initial");
        Step   handler = steps.get(step);
        if (handler == null) {
            return StepResult.failure("Unknown step: " + step, context);
        }
        return handler.run(args, context, llmResponse);
    }

    private StepResult advanceTo(String step, String[] args, Map<String, Object> context) {
        context.put("step", step);
        return executeStep(args, context, null);
    }

    private StepResult takeInstructions(String[] args, Map<String, Object> context, String llmResponse) {
        if (llmResponse != null && !llmResponse.trim().isEmpty()) {
            context.put("refactorInstructions", new String[] {llmResponse.trim()});
            return advanceTo("read_file", args, context);
        }
        return StepResult.failure("No instructions provided, refactoring cancelled", context);
    }

    private StepResult readFile(String[] args, Map<String, Object> context) {
        String filePathToRefactor = (String) context.get("filePath");
        if (filePathToRefactor == null) {
            return StepResult.failure("File path not found in context", context);
        }
        // Enforce the security policy before reading: never ship arbitrary
        // (traversal/outside-project/credential) file contents to the LLM.
        if (!settings.safeguards().rules().isFileAccessAllowed(filePathToRefactor)) {
            return StepResult.failure("Access denied: " + filePathToRefactor, context);
        }
        try {
            context.put("fileContent", TextFiles.readText(Paths.get(filePathToRefactor)));
        } catch (IOException | InvalidPathException e) {
            return StepResult.failure("Error reading file: " + e.getMessage(), context);
        }
        return advanceTo("generate_refactoring", args, context);
    }

    private StepResult generateRefactoring(Map<String, Object> context) {
        if (context.get("filePath") == null) {
            return StepResult.failure("Refactoring target file is unknown", context);
        }
        try {
            String aiResponse = requestRefactoring(context);
            context.put("aiResponse", aiResponse);
            context.put("step", "preview_refactoring");
            return StepResult.continuing("Generated refactoring:\n" + ChangePreview.of(aiResponse), context,
                    "Do you want to apply this refactoring? (yes/no/modify)")
                    .addressedToUser();
        } catch (LLMException | IllegalStateException e) {
            return StepResult.failure("Error generating refactoring: " + e.getMessage(), context);
        }
    }

    /** Asks the model to refactor the file in the context, following any instructions given. */
    private String requestRefactoring(Map<String, Object> context) {
        String   content      = (String) context.get("fileContent");
        String[] instructions = (String[]) context.get("refactorInstructions");
        String   path         = (String) context.get("filePath");

        String request = "Refactor the following code.";
        if (instructions != null && instructions.length > 0) {
            request += " Instructions: " + String.join(" ", instructions);
        }

        String prompt = TemplatePromptBuilder.refactor(settings.model().prompts())
                                             .with("code_content", content)
                                             .with("refactor_request", request)
                                             .with("language", path.endsWith(".java") ? "java" : "text")
                                             .build();
        return settings.model().completions().complete(new PromptData("", prompt), new HashMap<>());
    }

    private StepResult previewRefactoring(String[] args, Map<String, Object> context, String llmResponse) {
        // In non-interactive mode, automatically apply the refactoring. In auto mode during a
        // model's work, the question went to the model and its answer is in llmResponse.
        if (!InteractivePrompts.isOn() && !standIn.answersNow()) {
            return advanceTo("apply_refactoring", args, context);
        }

        switch (ChangeConsent.readFrom(llmResponse)) {
            case CANCEL:
                // Declined, not failed: nothing was rewritten because the user said so.
                return StepResult.interrupted(standIn.answersNow()
                        ? "Refactoring declined; who answered no, and why, is shown above"
                        : "Refactoring cancelled by user", context);
            case MODIFY:
                context.put("step", "modify_refactoring");
                return StepResult.continuing("Let's modify the refactoring", context,
                        "What would you like to change about the refactoring?").addressedToUser();
            case APPLY:
                return advanceTo("apply_refactoring", args, context);
            default:
                return StepResult.continuing("Please confirm", context,
                        "Please respond with 'yes' to apply, 'no' to cancel, or 'modify' to change the refactoring.")
                        .addressedToUser();
        }
    }

    private StepResult modifyRefactoring(String[] args, Map<String, Object> context, String llmResponse) {
        if (llmResponse == null || llmResponse.trim().isEmpty()) {
            return StepResult.success("No modifications provided", context);
        }
        String[] oldInstructions = (String[]) context.get("refactorInstructions");
        // refactorInstructions can be absent (e.g. refactor invoked with no instructions).
        String   existing        = (oldInstructions == null || oldInstructions.length == 0)
                ? ""
                : String.join(" ", oldInstructions) + " ";
        context.put("refactorInstructions", new String[] {existing + "(Modified: " + llmResponse + ")"});
        return advanceTo("generate_refactoring", args, context);
    }

    private StepResult applyRefactoring(Map<String, Object> context) {
        String aiResponse = (String) context.get("aiResponse");

        if (aiResponse == null || aiResponse.trim().isEmpty()) {
            OutputFormatter.printWarning("No AI response available to apply refactoring");
            return StepResult.success("No AI response available for refactoring", context);
        }
        if (!aiResponse.contains("```")) {
            OutputFormatter.printWarning("AI response did not contain a code block for refactoring");
            return StepResult.success("AI response did not contain a code block", context);
        }

        // Restrict the write to the originally resolved target file (the path validated when the
        // file was read), not any AI-supplied header path.
        String targetPath = (String) context.get("filePath");
        if (targetPath == null) {
            return StepResult.failure("Refactoring target file is unknown", context);
        }
        if (new RefactoredCodeWriter(targetPath, new FileQuestion(settings.safeguards()))
                .writeFrom(aiResponse) == 0) {
            OutputFormatter.printWarning(
                    "AI response contained a code block but no file was written");
            return StepResult.failure("Refactoring was not applied: no files were modified", context);
        }
        return StepResult.success("Refactoring applied successfully", context);
    }

    @Override
    public String getInitialPrompt(String[] args) {
        if (args == null || args.length == 0) {
            return "The user wants to refactor code but didn't specify which file. What file should be refactored?";
        }
        return null;
    }

    @Override
    public boolean supportsIterativeExecution(String[] args) {
        // Always support iterative execution for better interaction
        return true;
    }
}
