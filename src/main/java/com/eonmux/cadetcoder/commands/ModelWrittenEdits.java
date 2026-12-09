package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.CompletionService;
import com.eonmux.cadetcoder.ai.PromptBuilder;
import com.eonmux.cadetcoder.ai.PromptConstants;
import com.eonmux.cadetcoder.ai.PromptSettings;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;

/**
 * The edit operations a model writes for a {@code multiedit} request given in words.
 */
final class ModelWrittenEdits {

    /** How the model is told to write the edits a request in words describes. */
    private static final String EDIT_FORMAT =
            "\n\nYou must respond with a list of edit operations in the following format:\n"
            + "EDIT_START\n"
            + "OLD: <exact string to replace, including all whitespace>\n"
            + "NEW: <replacement string>\n"
            + "REPLACE_ALL: <true or false>\n"
            + "EDIT_END\n"
            + "\nYou can provide multiple EDIT_START/EDIT_END blocks for multiple edits.\n"
            + "IMPORTANT: The OLD string must match EXACTLY, including all spaces, tabs, and newlines.\n"
            + "For multi-line replacements, include all lines in the OLD and NEW sections.";

    /** Phrases that mark a request as written in words rather than as old/new pairs. */
    private static final String[] REQUEST_PHRASES =
            {"please", "can you", "could you", "would you", "i want", "i need", "help me"};

    private ModelWrittenEdits() {
    }

    /**
     * Whether a request is written in words, so the model has to turn it into operations, rather
     * than given as old/new pairs.
     *
     * @param parts the request's arguments, after the file
     * @return {@code true} for a single argument, an odd number of them, or one holding a phrase
     *         such as "please" or "can you"
     */
    static boolean areNeededFor(String[] parts) {
        if (parts.length % 2 != 0) {
            return true;
        }
        String combined = String.join(" ", parts).toLowerCase();
        for (String phrase : REQUEST_PHRASES) {
            if (combined.contains(phrase)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Asks the model for the edit operations a request in words describes.
     *
     * @param path        the file being edited
     * @param fileContent what the file holds now
     * @param request     what the person asked for
     * @param prompts     the model and context settings the prompt is built with
     * @return the operations the model wrote, empty when none parsed
     * @throws IllegalStateException when no AI client is available
     * @throws com.eonmux.cadetcoder.net.LLMException when the completion call fails
     */
    static List<EditOperation> askFor(Path path, String fileContent, String request,
                                      PromptSettings prompts) {
        // The format rules are part of the builder's system prompt, so the budget the user prompt
        // is cut to counts them.
        PromptBuilder promptBuilder = new PromptBuilder("multiedit",
                PromptConstants.EDIT_BLOCK_MAIN_SYSTEM,
                PromptConstants.SYSTEM_REMINDER + EDIT_FORMAT, prompts);
        promptBuilder.addCodeFile(path.toString(), fileContent);
        String systemPrompt = promptBuilder.buildSystemPrompt();

        // The file goes in the prompt. Without it the model was asked for OLD: text that matches
        // the file exactly, and had never been shown the file.
        String userPrompt = promptBuilder.buildPrompt(
                "Apply the following changes to " + path + ": " + request, null);

        String aiResponse = prompts.model().completions().complete(
                new PromptData(systemPrompt, userPrompt), new HashMap<>());
        List<EditOperation> operations = EditBlocks.parse(aiResponse);
        if (operations.isEmpty()) {
            OutputFormatter.printWarning("AI did not provide valid edit operations. Response:");
            OutputFormatter.printCodeBlock(aiResponse);
        }
        return operations;
    }
}
