package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.CompletionService;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.context.FilePathResolver.ResolvedPath;
import com.eonmux.cadetcoder.net.LLMException;
import com.eonmux.cadetcoder.prompts.TemplatePromptBuilder;
import com.eonmux.cadetcoder.ui.InteractivePrompts;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.ExitCode;
import com.eonmux.cadetcoder.util.TextFiles;
import picocli.CommandLine.Command;

import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Asks the model to explain what a file does.
 *
 * <p>Interactively the explanation is a dialogue that can find the file and answer follow-up
 * questions; with nobody to answer, it is a single explanation. Not thread-safe: the registry runs
 * one invocation of a command instance at a time.</p>
 */
@Command (name = "explain", description = "Explain code functionality and components")
public final class ExplainCommand implements IterativeCommand, CommandRegistry.InterruptibleCommand {

    private static final String EMPTY_FILE = "The file is empty - nothing to explain.";

    private static final String EXPLANATION_COMPLETE = "Explanation complete";

    private CommandRegistry.InterruptionContext interruptionContext;

    /** The conversation the dialogue holds, and the rules the file is put to. */
    private final TaskSettings settings;

    /** @param settings the conversation the dialogue holds, and the rules the file is put to */
    public ExplainCommand(TaskSettings settings) {
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    @Override
    public void setInterruptionContext(CommandRegistry.InterruptionContext context) {
        this.interruptionContext = context;
    }
    @Override
    public int execute(String[] args) {
        // When dispatched non-interactively (e.g. from chat/agent), there is no human to
        // answer mid-action prompts and nesting an IterativeExecutor would spin up a second
        // LLM loop. Run a deterministic single-shot explanation instead. The iterative,
        // back-and-forth dialogue is reserved for interactive/CLI use.
        if (!InteractivePrompts.isOn()) {
            return executeSingleShot(args);
        }

        IterativeExecutor executor = new IterativeExecutor(settings.conversation());
        return executor.execute(this, args);
    }

    /**
     * Runs a single, complete explanation without any iterative dialogue:
     * resolve the file path -> enforce the security policy -> read -> one LLM
     * call -> print the result. Used in non-interactive mode where there is
     * nobody to answer follow-up prompts.
     *
     * @return 0 on success, 1 on any failure (missing/ambiguous path, denied
     *         access, read error, or LLM error)
     */
    private int executeSingleShot(String[] args) {
        if (args.length < 1) {
            OutputFormatter.printError("No file path provided");
            return 1;
        }

        // Honor interruption requests before doing any work. Taken back, not failed: the
        // explanation did not happen because it was stopped, which is what ExitCode.INTERRUPTED
        // says and what every other command reports for the same event.
        if (CommandRegistry.InterruptibleCommand.stopWasAsked(interruptionContext)) {
            OutputFormatter.printWarning("Explanation cancelled by user");
            return ExitCode.INTERRUPTED;
        }

        Optional<String> readable = readablePath(args[0]);
        if (readable.isEmpty()) {
            return 1;
        }
        return explainOnce(readable.get());
    }

    /**
     * Resolves the path a single-shot run was given and checks it may be read, printing why not
     * when it cannot be.
     *
     * @return the resolved path, or empty when it is missing, ambiguous or denied
     */
    private Optional<String> readablePath(String filepath) {
        ResolvedPath resolved = settings.resolver().resolve(filepath, Paths.get("."));

        if (!resolved.exists()) {
            // Either no match or an ambiguous set of alternatives: with no human to
            // disambiguate, surface a clear diagnostic and stop.
            String message = resolved.getErrorMessage() != null
                    ? resolved.getErrorMessage()
                    : "File not found: " + filepath;
            OutputFormatter.printError(message);
            return Optional.empty();
        }

        String resolvedPath = resolved.getPath().toString();

        // Enforce the security policy before reading: never ship arbitrary
        // (traversal/outside-project/credential) file contents to the LLM.
        if (!settings.safeguards().rules().isFileAccessAllowed(resolvedPath)) {
            OutputFormatter.printError("Access denied: " + resolvedPath);
            return Optional.empty();
        }
        return Optional.of(resolvedPath);
    }

    private int explainOnce(String resolvedPath) {
        try {
            String fileContent = TextFiles.readText(Paths.get(resolvedPath));

            if (fileContent.trim().isEmpty()) {
                OutputFormatter.printSuccess(EMPTY_FILE);
                return 0;
            }

            String response = requestExplanation(fileContent, resolvedPath);

            OutputFormatter.printSuccess("AI Explanation:");
            OutputFormatter.printCodeBlock(response);
            return 0;
        } catch (IOException | LLMException | IllegalStateException e) {
            OutputFormatter.printError("Error explaining file: " + e.getMessage());
            return 1;
        }
    }

    /**
     * Builds the explanation prompt from the shared template and performs a single
     * LLM completion. Centralizes the prompt construction so the single-shot and
     * iterative paths stay in lockstep.
     */
    private String requestExplanation(String fileContent, String filePath) {
        String prompt = TemplatePromptBuilder.explain(settings.model().prompts())
                                             .with("code_content", fileContent)
                                             .with("explanation_request",
                                                     "Please explain this " + filePath + " file")
                                             .build();

        PromptData promptData = new PromptData("", prompt);
        return settings.model().completions().complete(promptData, new HashMap<>());
    }


    @Override
    public String getUsage() {
        return "explain <filepath>";
    }

    @Override
    public StepResult executeStep(String[] args, Map<String, Object> context, String llmResponse) {
        String step = (String) context.getOrDefault("step", "initial");

        // Honor interruption requests before processing the next step
        if (CommandRegistry.InterruptibleCommand.stopWasAsked(interruptionContext)) {
            return StepResult.interrupted("Explanation cancelled by user", context);
        }

        switch (step) {
            case "initial":
                return start(args, context);
            case "search_file":
                return fileSearch(args, context).searchFile(llmResponse);
            case "select_file":
                return fileSearch(args, context).selectFile(llmResponse);
            case "read_file":
                return readFile(args, context);
            case "generate_explanation":
                return generateExplanation(context);
            case "follow_up":
                return followUp(context, llmResponse);
            default:
                return StepResult.failure("Unknown step: " + step, context);
        }
    }

    @Override
    public String getInitialPrompt(String[] args) {
        if (args.length < 1) {
            return "The user wants to explain a file but didn't specify which one. What file should be explained?";
        }
        return null;
    }

    @Override
    public boolean supportsIterativeExecution(String[] args) {
        return true;
    }

    /** The first step: reads the path given, or opens the dialogue that finds one. */
    private StepResult start(String[] args, Map<String, Object> context) {
        if (args.length < 1) {
            context.put("step", "search_file");
            return StepResult.continuing("No file path provided",
                    context,
                    "What file would you like me to explain? Please provide the file name or pattern to search for.");
        }

        String       filepath = args[0];
        ResolvedPath resolved = settings.resolver().resolve(filepath, Paths.get("."));
        if (!resolved.exists()) {
            return fileSearch(args, context).reportMissing(filepath, resolved);
        }
        return proceedToRead(args, context, resolved.getPath().toString());
    }

    private ExplainFileSearch fileSearch(String[] args, Map<String, Object> context) {
        return new ExplainFileSearch(context, filepath -> proceedToRead(args, context, filepath),
                                     settings.resolver());
    }

    private StepResult proceedToRead(String[] args, Map<String, Object> context, String filepath) {
        context.put("filepath", filepath);
        context.put("step", "read_file");
        return executeStep(args, context, null);
    }

    private StepResult readFile(String[] args, Map<String, Object> context) {
        String filepathToRead = (String) context.get("filepath");
        // Enforce the security policy before reading: never ship arbitrary
        // (traversal/outside-project/credential) file contents to the LLM.
        if (!settings.safeguards().rules().isFileAccessAllowed(filepathToRead)) {
            return StepResult.failure("Access denied: " + filepathToRead, context);
        }
        String fileContent;
        try {
            fileContent = TextFiles.readText(Paths.get(filepathToRead));
        } catch (IOException | InvalidPathException e) {
            return StepResult.failure("Error reading file: " + e.getMessage(), context);
        }

        if (fileContent.trim().isEmpty()) {
            return StepResult.success(EMPTY_FILE, context);
        }
        context.put("fileContent", fileContent);
        context.put("step", "generate_explanation");
        return executeStep(args, context, null);
    }

    private StepResult generateExplanation(Map<String, Object> context) {
        String fileContent = (String) context.get("fileContent");
        String filePath    = (String) context.get("filepath");

        String response;
        try {
            response = requestExplanation(fileContent, filePath);
        } catch (LLMException | IllegalStateException e) {
            return StepResult.failure("Error generating explanation: " + e.getMessage(), context);
        }

        OutputFormatter.printSuccess("AI Explanation:");
        OutputFormatter.printCodeBlock(response);

        context.put("explanation", response);

        // In non-interactive mode, skip follow-up questions
        if (!InteractivePrompts.isOn()) {
            return StepResult.success(EXPLANATION_COMPLETE, context);
        }

        context.put("step", "follow_up");
        return StepResult.continuing("", context,
                "Would you like me to explain any specific part in more detail?");
    }

    private StepResult followUp(Map<String, Object> context, String llmResponse) {
        if (!asksFollowUp(llmResponse)) {
            return StepResult.success(EXPLANATION_COMPLETE, context);
        }

        String response;
        try {
            response = settings.model().completions()
                               .complete(new PromptData("", followUpPrompt(context, llmResponse)),
                                         new HashMap<>());
        } catch (LLMException | IllegalStateException e) {
            return StepResult.failure(
                    "Error generating follow-up explanation: " + e.getMessage(),
                    context);
        }

        OutputFormatter.printSuccess("Follow-up Explanation:");
        OutputFormatter.printCodeBlock(response);

        return StepResult.continuing("", context,
                "Do you have any other questions about this code?");
    }

    /** The follow-up question, with the explanation it follows and the code it is about. */
    private static String followUpPrompt(Map<String, Object> context, String question) {
        String fileContent         = (String) context.get("fileContent");
        String previousExplanation = (String) context.get("explanation");
        return "Previous explanation:\n" + previousExplanation +
               "\n\nFollow-up question: " + question +
               "\n\nPlease provide a detailed explanation for this specific question about the code:\n" +
               fileContent;
    }

    /** Whether an answer to "anything else?" is a question rather than a no or a done. */
    private static boolean asksFollowUp(String llmResponse) {
        return llmResponse != null && !llmResponse.trim().isEmpty() &&
               !llmResponse.toLowerCase().contains("no") &&
               !llmResponse.toLowerCase().contains("done");
    }
}
