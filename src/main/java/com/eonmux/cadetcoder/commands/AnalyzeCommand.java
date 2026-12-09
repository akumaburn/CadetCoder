package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.CompletionService;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.context.FilePathResolver.ResolvedPath;
import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.net.LLMException;
import com.eonmux.cadetcoder.prompts.TemplatePromptBuilder;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.InteractivePrompts;
import com.eonmux.cadetcoder.util.TextFiles;
import picocli.CommandLine.Command;

import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Sends one file to the model for a review of its structure and quality.
 *
 * <p>Interactively, a missing or unknown path opens a short dialogue that finds the file; with
 * nobody to answer, the command fails fast instead. Not thread-safe: the registry runs one
 * invocation of a command instance at a time.</p>
 */
@Command (name = "analyze", description = "Analyze a file's structure and quality")
public final class AnalyzeCommand implements IterativeCommand, CommandRegistry.InterruptibleCommand {

    /**
     * Upper bound on the number of characters of file content shipped to the LLM. Whole files are
     * read into memory and embedded in the prompt; without a cap a very large file would blow the
     * model's context window (and balloon token cost). When a file exceeds this size we send the
     * leading {@code MAX_CONTENT_CHARS} characters followed by an explicit truncation note so the
     * analysis is still useful and the truncation is transparent rather than silent.
     */
    static final int MAX_CONTENT_CHARS = 60_000;

    private static final String SYSTEM_PROMPT =
            "You are a code analysis expert. Analyze the provided code for structure, quality, potential issues, and provide constructive feedback.";

    private static final String LOG_TOPIC = "Code Analysis";

    private CommandRegistry.InterruptionContext interruptionContext;

    /** The conversation the dialogue holds, and the rules the file is put to. */
    private final TaskSettings settings;

    /** @param settings the conversation the dialogue holds, and the rules the file is put to */
    public AnalyzeCommand(TaskSettings settings) {
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    @Override
    public void setInterruptionContext(CommandRegistry.InterruptionContext context) {
        this.interruptionContext = context;
    }

    @Override
    public int execute(String[] args) {
        IterativeExecutor executor = new IterativeExecutor(settings.conversation());
        return executor.execute(this, args);
    }


    @Override
    public String getUsage() {
        return "analyze <filepath>";
    }

    @Override
    public StepResult executeStep(String[] args, Map<String, Object> context, String llmResponse) {
        String step = (String) context.getOrDefault("step", "initial");

        switch (step) {
            case "initial":
                return start(args, context);
            case "select_alternative":
                return fileSearch(args, context).selectAlternative(llmResponse);
            case "search_file":
                return fileSearch(args, context).searchFile(llmResponse);
            case "select_file":
                return fileSearch(args, context).selectFile(llmResponse);
            case "read_file":
                return analyzeFile(context);
            default:
                return StepResult.failure("Unknown step: " + step, context);
        }
    }

    @Override
    public String getInitialPrompt(String[] args) {
        // If no file path provided, ask the LLM which file to analyze -- but only in interactive
        // mode. Non-interactive runs follow the single-shot contract: there is no human (and we must
        // not have the model invent a target), so return no prompt and let executeStep("initial")
        // fail fast with the usage.
        if (args.length < 1 && isInteractive()) {
            return "The user wants to analyze a file but didn't specify which one. What file should be analyzed?";
        }
        return null;
    }

    @Override
    public boolean supportsIterativeExecution(String[] args) {
        return true;
    }

    /**
     * Whether the process is running interactively. Mirrors {@link IterativeExecutor}'s reading of
     * the {@code cadet.interactive} system property (default {@code true}) so the command's
     * single-shot vs. dialog behavior stays in lockstep with the executor.
     */
    static boolean isInteractive() {
        return InteractivePrompts.isOn();
    }

    /**
     * Caps file content embedded in the LLM prompt at {@link #MAX_CONTENT_CHARS} characters. When
     * the content is longer it is truncated to the leading window and an explicit ASCII note is
     * appended so the truncation is transparent to both the model and anyone reading the prompt.
     */
    static String capContent(String content) {
        if (content == null || content.length() <= MAX_CONTENT_CHARS) {
            return content;
        }
        return content.substring(0, MAX_CONTENT_CHARS)
               + "\n\n... [content truncated: showing the first " + MAX_CONTENT_CHARS
               + " of " + content.length() + " characters] ...\n";
    }

    /** The first step: reads the path given, or opens the dialogue that finds one. */
    private StepResult start(String[] args, Map<String, Object> context) {
        if (args.length < 1) {
            return askForFile(context);
        }
        String       filepath = args[0];
        ResolvedPath resolved = settings.resolver().resolve(filepath, Paths.get("."));
        if (resolved.exists()) {
            return proceedToRead(args, context, resolved.getPath().toString());
        }
        // A missing path cannot trigger an interactive search/select dialog when there is nobody
        // to answer it; report the failure directly.
        if (!isInteractive()) {
            return StepResult.failure("File not found: " + filepath, context);
        }
        return fileSearch(args, context).reportMissing(filepath, resolved);
    }

    private StepResult askForFile(Map<String, Object> context) {
        // Non-interactive single-shot contract: with no human to answer the follow-up, do not open
        // a search/select dialog that can never be satisfied -> fail fast with the usage instead.
        if (!isInteractive()) {
            return StepResult.failure(
                    "No file path provided. Usage: " + CommandUsage.render(getUsage()), context);
        }
        context.put("step", "search_file");
        return StepResult.continuing("No file path provided",
                context,
                "What file would you like me to analyze? Please provide the file name or pattern to search for.");
    }

    private AnalyzeFileSearch fileSearch(String[] args, Map<String, Object> context) {
        return new AnalyzeFileSearch(context, filepath -> proceedToRead(args, context, filepath),
                                     settings.resolver(), settings.failures());
    }

    private StepResult proceedToRead(String[] args, Map<String, Object> context, String filepath) {
        context.put("filepath", filepath);
        context.put("step", "read_file");
        return executeStep(args, context, null);
    }

    /** Reads the chosen file and returns the model's analysis of it. */
    private StepResult analyzeFile(Map<String, Object> context) {
        String filePathToAnalyze = (String) context.get("filepath");
        if (filePathToAnalyze == null) {
            return StepResult.failure("Error: No file path was set", context);
        }
        // Enforce the security policy before reading: never ship arbitrary
        // (traversal/outside-project/credential) file contents to the LLM.
        if (!settings.safeguards().rules().isFileAccessAllowed(filePathToAnalyze)) {
            return StepResult.failure("Access denied: " + filePathToAnalyze, context);
        }
        try {
            String     rawContent  = TextFiles.readText(Paths.get(filePathToAnalyze));
            PromptData prompt      = analysisPrompt(filePathToAnalyze, rawContent);
            long       aiStartTime = settings.conversation().ticker().nanos();
            String     response    = settings.model().completions().complete(prompt, new HashMap<>());
            long       aiDuration  = settings.conversation().ticker().since(aiStartTime).toMillis();
            logAnalysis(filePathToAnalyze, rawContent.length(), aiDuration, response);
            return StepResult.success("AI Analysis:\n" + response, context);
        } catch (IOException | InvalidPathException | LLMException | IllegalStateException e) {
            settings.failures().handleException(e);
            return StepResult.failure("Error reading file: " + e.getMessage(), context);
        }
    }

    /** The prompt for one file, its content capped so a very large file cannot overflow the context. */
    private PromptData analysisPrompt(String filePath, String rawContent) {
        String prompt = TemplatePromptBuilder.analyze(settings.model().prompts())
                                             .with("code_content", capContent(rawContent))
                                             .with("analysis_request",
                                                     "Please analyze this " + filePath + " file")
                                             .build();
        return new PromptData(SYSTEM_PROMPT, prompt);
    }

    private static void logAnalysis(String filePath, int fileSize, long aiDuration, String response) {
        DebugLogger debugLogger = DebugLogger.getInstance();
        debugLogger.debug(LOG_TOPIC, String.format("FILE: %s", filePath));
        debugLogger.debug(LOG_TOPIC, String.format("FILE_SIZE: %d characters", fileSize));
        if (fileSize > MAX_CONTENT_CHARS) {
            debugLogger.debug(LOG_TOPIC, String.format(
                    "TRUNCATED: sent first %d of %d characters to the model",
                    MAX_CONTENT_CHARS, fileSize));
        }
        debugLogger.debug(LOG_TOPIC, String.format("DURATION: %dms", aiDuration));
        debugLogger.debug(LOG_TOPIC, String.format("RESPONSE_LENGTH: %d characters",
                response != null ? response.length() : 0));
        debugLogger.debug(LOG_TOPIC, "=== AI CODE ANALYSIS START ===");
        debugLogger.debug(LOG_TOPIC, response != null ? response : "<null>");
        debugLogger.debug(LOG_TOPIC, "=== AI CODE ANALYSIS END ===");
    }
}
