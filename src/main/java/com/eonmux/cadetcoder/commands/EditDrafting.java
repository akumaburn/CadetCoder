package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.CompletionService;
import com.eonmux.cadetcoder.ai.PromptBuilder;
import com.eonmux.cadetcoder.ai.PromptConstants;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.net.LLMException;
import com.eonmux.cadetcoder.ui.InteractivePrompts;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.Ticker;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The steps of {@code edit} that draft its change: assembling what the model is shown for the
 * request, and asking the model for the change.
 *
 * <p>Not thread-safe: it belongs to one {@link EditCommand} and runs on the thread driving that
 * command's run.</p>
 */
final class EditDrafting {

    /** A file name with an extension, as a reply naming the files to edit writes one. */
    private static final Pattern FILE_NAME = Pattern.compile("([\\w\\-/\\.]+\\.[a-zA-Z]+)");

    private final EditCommand    owner;
    /** The files the session has seen, which a file the prompt carries whole joins. */
    private final ReadBeforeEdit reads;

    /**
     * @param owner the command whose steps these are, which logs them and takes the next step
     * @param reads the files the session has seen, which a file the prompt carries whole joins
     */
    EditDrafting(EditCommand owner, ReadBeforeEdit reads) {
        this.owner = owner;
        this.reads = reads;
    }

    /**
     * The {@code prepare_edit} step: the files the request names, the snippets a search returns for
     * it, and the project's source tree.
     *
     * @param args    the command's arguments
     * @param context the run's context, holding {@code editRequest}
     * @return the next step's result
     */
    StepResult prepare(String[] args, Map<String, Object> context) {
        String editReq = (String) context.get("editRequest");
        owner.logStep("Preparing edit request", editReq);
        owner.addContext("editRequest", editReq);
        OutputFormatter.printHeader("Preparing edit: " + editReq);
        PromptBuilder promptBuilder = startPrompt(editReq, context);

        owner.logStep("Searching for relevant code snippets");
        long         searchStartTime = ticker().nanos();
        List<String> snippets;
        try {
            snippets = owner.prompts().project().index().open().searchRelevantSnippets(editReq);
        } catch (IOException | IllegalStateException e) {
            return StepResult.failure("Error preparing edit: " + e.getMessage(), context);
        }
        long searchDuration = ticker().since(searchStartTime).toMillis();
        owner.logDataProcessing("Context search", "snippets", snippets.size(), searchDuration);
        return withSnippets(args, context, promptBuilder, snippets);
    }

    /**
     * Saves the session for undo and starts the prompt with the files this edit should see whole:
     * the ones it names, and the ones the project always wants ({@code context.priorityFiles}).
     */
    private PromptBuilder startPrompt(String editReq, Map<String, Object> context) {
        owner.logStep("Saving session state for undo functionality");
        owner.settings().conversation().session().store().saveState();
        owner.logStep("Initializing prompt builder for edit command");
        PromptBuilder promptBuilder = new PromptBuilder("edit",
                PromptConstants.EDIT_BLOCK_MAIN_SYSTEM,
                PromptConstants.SYSTEM_REMINDER, owner.prompts());
        context.put(EditCommand.LOADED_FILES, new LinkedHashMap<>(
                owner.loadContextFiles(editReq, promptBuilder, workingDirectory())));
        return promptBuilder;
    }

    /**
     * Records what the search found and goes on to the change, or asks which files to edit when
     * the search named none and someone is there to say.
     */
    private StepResult withSnippets(String[] args, Map<String, Object> context,
                                    PromptBuilder promptBuilder, List<String> snippets) {
        List<String> targetFiles = filesNamedIn(snippets);
        context.put("targetFiles", targetFiles);
        context.put("promptBuilder", promptBuilder);
        context.put("fileContent", promptDetails(snippets));

        // In non-interactive mode the edit goes on without named files: the model names them.
        if (!targetFiles.isEmpty() || !InteractivePrompts.isOn()) {
            return owner.continueAt("generate_changes", args, context);
        }
        context.put("step", "identify_files");
        return StepResult.continuing("No specific files identified for editing", context,
                "Which file(s) should I edit for this request: " + context.get("editRequest") + "?");
    }

    /**
     * The files the search's snippets come from, each named once.
     *
     * @param snippets the snippets, each opened by a {@code File: } line
     * @return the names, in the order they first appear
     */
    private static List<String> filesNamedIn(List<String> snippets) {
        List<String> files = new ArrayList<>();
        for (String snippet : snippets) {
            int newlineIndex = snippet.indexOf("\n");
            if (!snippet.startsWith("File: ") || newlineIndex <= 0) {
                continue;
            }
            String file = snippet.substring(6, newlineIndex).trim();
            if (!files.contains(file)) {
                files.add(file);
            }
        }
        return files;
    }

    /**
     * The details that follow the request in the prompt: the snippets, then the source tree.
     *
     * @param snippets what the search returned
     * @return the text of the details
     */
    private String promptDetails(List<String> snippets) {
        String sourceTree = SourceTree.of(workingDirectory(), owner.settings().treeWalk());
        if (snippets.isEmpty()) {
            return "SOURCE TREE:\n" + sourceTree;
        }
        return "\n\nPOTENTIALLY RELEVANT SNIPPETS:\n"
               + String.join("\n\n", snippets)
               + "\n\nSOURCE TREE:\n"
               + sourceTree;
    }

    /**
     * The {@code identify_files} step: the files the reply names become the edit's targets, and
     * are put in the prompt.
     *
     * @param args        the command's arguments
     * @param context     the run's context
     * @param llmResponse the answer to which files to edit
     * @return the next step's result
     */
    StepResult takeNamedFiles(String[] args, Map<String, Object> context, String llmResponse) {
        if (llmResponse == null || llmResponse.trim().isEmpty()) {
            return StepResult.failure("No files specified, edit cancelled", context);
        }
        List<String> targetFiles = fileNamesIn(llmResponse);
        if (targetFiles.isEmpty()) {
            return StepResult.continuing("No valid files identified",
                    context,
                    "Please specify the file names more clearly. For example: 'Edit Main.java' or 'Edit src/Main.java'");
        }
        context.put("targetFiles", targetFiles);
        // Named so the model could be shown them, so they go in the prompt.
        if (context.get("promptBuilder") instanceof PromptBuilder builder) {
            Map<String, Path> loaded = loadedFiles(context);
            loaded.putAll(owner.loadContextFiles(llmResponse, builder, workingDirectory()));
            context.put(EditCommand.LOADED_FILES, loaded);
        }
        return owner.continueAt("generate_changes", args, context);
    }

    private static List<String> fileNamesIn(String response) {
        List<String> files   = new ArrayList<>();
        Matcher      matcher = FILE_NAME.matcher(response);
        while (matcher.find()) {
            files.add(matcher.group(1));
        }
        return files;
    }

    /**
     * The {@code generate_changes} step: asks the model for the change, and shows it for approval.
     *
     * @param context the run's context, holding the request and the prompt prepared for it
     * @return the question whether to apply the change, or why there is none
     */
    StepResult generate(Map<String, Object> context) {
        String        editRequestStr = (String) context.get("editRequest");
        PromptBuilder promptBuilder  = (PromptBuilder) context.get("promptBuilder");
        String        fileContent    = (String) context.get("fileContent");

        // The builder holds the files the request names; the search's snippets and the source tree
        // follow them, so a cut to the budget gives those up first.
        String userPrompt = promptBuilder.buildPrompt(editRequestStr, fileContent);
        markShownFilesRead(context, promptBuilder, userPrompt);
        if (owner.shouldInterrupt()) {
            return StepResult.interrupted("Edit operation interrupted by user", context);
        }

        String aiResponse;
        try {
            aiResponse = askModel(new PromptData(promptBuilder.buildSystemPrompt(), userPrompt),
                                  editRequestStr);
        } catch (LLMException | IllegalStateException e) {
            return StepResult.failure("Error generating changes: " + e.getMessage(), context);
        }
        return preview(aiResponse, context);
    }

    /**
     * Keeps the reply for the step that applies it, and asks whether to.
     *
     * @param aiResponse the model's reply
     * @param context    the run's context
     * @return the question, put to the person, with the change it is about
     */
    private static StepResult preview(String aiResponse, Map<String, Object> context) {
        context.put("aiResponse", aiResponse);
        context.put("step", "preview_changes");

        String preview = ChangePreview.of(aiResponse != null ? aiResponse : "");
        return StepResult.continuing("Generated changes:\n" + (aiResponse != null ? preview : "<No response received>"), context,
                "Do you want to apply these changes? (yes/no/modify)")
                .addressedToUser();
    }

    /**
     * Counts as read the loaded files the prompt carries whole.
     *
     * <p>The model that writes this edit's blocks is handed these files in this request, so it has
     * read them in the only sense that matters -- but only those the prompt carries whole. See
     * ReadBeforeEdit.</p>
     */
    private void markShownFilesRead(Map<String, Object> context, PromptBuilder promptBuilder,
                                    String userPrompt) {
        for (Map.Entry<String, Path> loaded : loadedFiles(context).entrySet()) {
            if (promptBuilder.showsWhole(loaded.getKey(), userPrompt)) {
                reads.sawContents(loaded.getValue());
            }
        }
    }

    /** @return what the time a search and the model's answer took is measured on */
    private Ticker ticker() {
        return owner.settings().conversation().ticker();
    }

    /**
     * Sends the prompt and records the reply in the debug log.
     *
     * @param promptData the system and user prompts
     * @param request    the edit request, named in the log
     * @return the model's reply
     */
    private String askModel(PromptData promptData, String request) {
        long   aiStartTime = ticker().nanos();
        String aiResponse  = owner.settings().model().completions().complete(promptData,
                                                                             new HashMap<>());
        long   aiDuration  = ticker().since(aiStartTime).toMillis();

        owner.logDebug("AI Response", String.format("REQUEST: %s", request));
        owner.logDebug("AI Response", "MODEL: edit");
        owner.logDebug("AI Response", String.format("DURATION: %dms", aiDuration));
        owner.logDebug("AI Response", String.format("RESPONSE_LENGTH: %d characters", aiResponse != null ? aiResponse.length() : 0));
        owner.logDebug("AI Response", "=== AI EDIT RESPONSE START ===");
        owner.logDebug("AI Response", aiResponse != null ? aiResponse : "<null>");
        owner.logDebug("AI Response", "=== AI EDIT RESPONSE END ===");
        return aiResponse;
    }

    /**
     * The files loaded into this edit's prompt so far.
     *
     * @param context the edit's context
     * @return a copy of them, by the name the prompt shows; empty when the context holds none
     */
    private static Map<String, Path> loadedFiles(Map<String, Object> context) {
        Map<String, Path> files = new LinkedHashMap<>();
        if (context.get(EditCommand.LOADED_FILES) instanceof Map<?, ?> held) {
            held.forEach((name, file) -> {
                if (name instanceof String shown && file instanceof Path path) {
                    files.put(shown, path);
                }
            });
        }
        return files;
    }

    private static Path workingDirectory() {
        return Paths.get(System.getProperty("user.dir"));
    }
}
