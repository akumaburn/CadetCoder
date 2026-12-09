package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.CompletionService;
import com.eonmux.cadetcoder.net.LLMException;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.InteractivePrompts;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import picocli.CommandLine.Command;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Asks the model for one kind of suggestion (tests, refactors, documentation and so on) about a
 * file.
 *
 * <p>Not thread-safe: the registry runs one invocation of a command instance at a time.</p>
 */
@Command (name = "suggest", description = "Suggest tests, refactors or improvements for a file")
public final class SuggestCommand implements IterativeCommand, CommandRegistry.InterruptibleCommand {

    private static final String TYPE_QUESTION =
            "What type of suggestions would you like? (improvements/tests/refactoring/documentation/performance)";

    private static final String TYPE_CHOICES =
            "Please choose from: improvements, tests, refactoring, documentation, or performance";

    private static final String SUGGESTIONS_COMPLETE = "Suggestions complete";

    private static final String FILE_PATH = "filePath";

    private CommandRegistry.InterruptionContext interruptionContext;

    /** The conversation the dialogue holds, and the rules the file is put to. */
    private final TaskSettings settings;

    /** @param settings the conversation the dialogue holds, and the rules the file is put to */
    public SuggestCommand(TaskSettings settings) {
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
        return "suggest <improvements|tests|refactoring|documentation|performance> [filepath]";
    }

    @Override
    public StepResult executeStep(String[] args, Map<String, Object> context, String llmResponse) {
        // Asked before every step, so a stopped run neither searches for the file nor spends a
        // request on suggestions nobody is waiting for.
        if (CommandRegistry.InterruptibleCommand.stopWasAsked(interruptionContext)) {
            return StepResult.interrupted("Suggestions cancelled by user", context);
        }
        return takeStep(args, context, llmResponse);
    }

    /** Takes the step the context is at. */
    private StepResult takeStep(String[] args, Map<String, Object> context, String llmResponse) {
        String step = (String) context.getOrDefault("step", "initial");

        switch (step) {
            case "initial":
                return start(args, context);
            case "get_suggestion_type":
                return readSuggestionType(context, llmResponse);
            case "get_file":
                return fileSearch(args, context).locateAnswer(llmResponse);
            case "search_file":
                return fileSearch(args, context).searchFile(llmResponse);
            case "select_file":
                return fileSearch(args, context).selectFile(llmResponse);
            case "read_file":
                return readFile(args, context);
            case "generate_suggestions":
                return generateSuggestions(context);
            case "ask_for_more":
                return askForMore(context, llmResponse);
            case "get_additional_type":
                return readAdditionalType(args, context, llmResponse);
            default:
                return StepResult.failure("Unknown step: " + step, context);
        }
    }

    @Override
    public String getInitialPrompt(String[] args) {
        if (args.length < 1) {
            return "The user wants code suggestions but didn't specify what type. What kind of suggestions should we provide?";
        }
        // An invalid/path-looking first argument must be rejected by executeStep BEFORE any AI
        // call; returning null here suppresses the iterative executor's initial LLM prompt so the
        // type-validation failure is surfaced instead of silently asking the model for a file.
        if (!SuggestionType.isKnown(args[0].trim().toLowerCase())) {
            return null;
        }
        if (args.length < 2) {
            return "The user wants " +
                   args[0] +
                   " suggestions but didn't specify which file. What file should we analyze?";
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

    /** The first step: takes the suggestion type and file given, asking for whichever is missing. */
    private StepResult start(String[] args, Map<String, Object> context) {
        if (args.length < 1) {
            context.put("step", "get_suggestion_type");
            return StepResult.continuing("No suggestion type specified", context, TYPE_QUESTION);
        }

        String suggestionType = args[0].trim().toLowerCase();
        if (!SuggestionType.isKnown(suggestionType)) {
            return rejectSuggestionType(args[0], context);
        }
        context.put("suggestionType", suggestionType);

        if (args.length < 2) {
            context.put("step", "get_file");
            return StepResult.continuing("Suggestion type: " + suggestionType, context,
                    "Which file would you like suggestions for? Please provide the file path.");
        }
        return fileSearch(args, context).locate(args[1]);
    }

    /**
     * Fails on a first argument that is not a suggestion type. The contract is
     * "suggest &lt;type&gt; [filepath]", and a path given first is never silently taken as the type.
     */
    private StepResult rejectSuggestionType(String given, Map<String, Object> context) {
        return StepResult.failure(
                SuggestionType.whyNotOne(given) + " Usage: " + CommandUsage.render(getUsage())
                + " (valid types: improvements, tests, refactoring, documentation, performance)",
                context);
    }

    private static StepResult readSuggestionType(Map<String, Object> context, String llmResponse) {
        if (SuggestionType.nothingIn(llmResponse)) {
            return StepResult.failure("No suggestion type provided, cancelled", context);
        }
        String type = llmResponse.trim().toLowerCase();
        if (!SuggestionType.isKnown(type)) {
            return StepResult.continuing("Invalid suggestion type", context, TYPE_CHOICES);
        }
        context.put("suggestionType", type);
        context.put("step", "get_file");
        return StepResult.continuing("Suggestion type: " + type, context,
                "Which file would you like " + type + " suggestions for?");
    }

    private SuggestFileSearch fileSearch(String[] args, Map<String, Object> context) {
        return new SuggestFileSearch(context, filePath -> proceedToRead(args, context, filePath),
                                     settings.treeWalk());
    }

    private StepResult proceedToRead(String[] args, Map<String, Object> context, String filePath) {
        context.put(FILE_PATH, filePath);
        context.put("step", "read_file");
        return executeStep(args, context, null);
    }

    private StepResult readFile(String[] args, Map<String, Object> context) {
        String filePathToRead = (String) context.get(FILE_PATH);
        if (filePathToRead == null) {
            return StepResult.failure("Error: no file path specified", context);
        }
        // Enforce the security policy before reading: never ship arbitrary
        // (traversal/outside-project/credential) file contents to the LLM.
        if (!settings.safeguards().rules().isFileAccessAllowed(filePathToRead)) {
            return StepResult.failure("Access denied: " + filePathToRead, context);
        }
        String content;
        try {
            content = Files.readString(Paths.get(filePathToRead));
        } catch (IOException | InvalidPathException e) {
            return StepResult.failure("Error reading file: " + e.getMessage(), context);
        }
        if (content.trim().isEmpty()) {
            return StepResult.success("The file is empty - no suggestions possible.", context);
        }

        context.put("fileContent", content);
        context.put("step", "generate_suggestions");
        return executeStep(args, context, null);
    }

    private StepResult generateSuggestions(Map<String, Object> context) {
        String suggestType = (String) context.get("suggestionType");
        String content     = (String) context.get("fileContent");
        String path        = (String) context.get(FILE_PATH);

        OutputFormatter.printHeader("Generating " + suggestType + " suggestions for " + path);

        String response;
        try {
            response = settings.model().completions().complete(
                    SuggestionType.promptFor(settings.model().prompts(), suggestType, content),
                    new HashMap<>());
        } catch (LLMException | IllegalStateException e) {
            return StepResult.failure("Error generating suggestions: " + e.getMessage(), context);
        }

        OutputFormatter.printInfo("AI Suggestions:");
        OutputFormatter.printCodeBlock(response);
        context.put("suggestions", response);
        return offerMore(context);
    }

    /** Offers suggestions of another kind, unless nobody is there to answer. */
    private static StepResult offerMore(Map<String, Object> context) {
        if (!InteractivePrompts.isOn()) {
            return StepResult.success(SUGGESTIONS_COMPLETE, context);
        }

        context.put("step", "ask_for_more");
        return StepResult.continuing("", context,
                "Would you like suggestions for a different aspect of this code? (yes/no)");
    }

    private static StepResult askForMore(Map<String, Object> context, String llmResponse) {
        if (YesAnswer.in(llmResponse)) {
            context.put("step", "get_additional_type");
            return StepResult.continuing("",
                    context,
                    "What other type of suggestions would you like? (improvements/tests/refactoring/documentation/performance)");
        }
        return StepResult.success(SUGGESTIONS_COMPLETE, context);
    }

    private StepResult readAdditionalType(String[] args, Map<String, Object> context, String llmResponse) {
        if (SuggestionType.nothingIn(llmResponse)) {
            return StepResult.success("No additional suggestions requested", context);
        }
        String type = llmResponse.trim().toLowerCase();
        if (!SuggestionType.isKnown(type)) {
            return StepResult.continuing("Invalid suggestion type", context, TYPE_CHOICES);
        }
        context.put("suggestionType", type);
        context.put("step", "generate_suggestions");
        return executeStep(args, context, null);
    }
}
