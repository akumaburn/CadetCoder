package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.CompletionService;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.net.LLMException;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.ProgramOutput;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The part of the {@code commit} dialogue that settles the message when none was given: offer a
 * suggestion from the model, let the person take, edit or refuse it, or take the message they type.
 *
 * <p>Each method is one step of the dialogue. Once the message is settled, a step sets the
 * context's next step to {@code check_staging} and calls {@code proceed}, which runs it at once.
 * Stateless beyond the model it asks.</p>
 */
final class CommitMessageDialogue {

    private static final String MESSAGE_PROMPT = "Please provide a commit message:";

    /** Asks the model for a suggested message. */
    private final CompletionService completions;

    /** @param completions asks the model for a suggested message */
    CommitMessageDialogue(CompletionService completions) {
        this.completions = completions;
    }

    /**
     * Shows the status and offers to suggest a message.
     *
     * @param context the dialogue's context, holding the status
     * @return the step's result
     */
    StepResult showStatus(Map<String, Object> context) {
        String gitStatus = (String) context.get("status");
        OutputFormatter.printHeader("Git Status:");
        ProgramOutput.println(gitStatus);

        // Always offer to suggest a commit message since we can't easily check git status
        context.put("step", "suggest_message");
        return StepResult.continuing("", context,
                "Would you like me to suggest a commit message based on your changes? (yes/no)");
    }

    /**
     * Asks the model for a suggestion when the person wants one, and the person for a message
     * otherwise or when the model cannot be reached.
     *
     * @param context the dialogue's context
     * @param answer  the person's answer to the offer
     * @return the step's result
     */
    StepResult suggest(Map<String, Object> context, String answer) {
        if (answer == null || !answer.toLowerCase().contains("yes")) {
            return askForMessage(context);
        }
        try {
            String suggestedMessage = requestSuggestion();
            context.put("suggestedMessage", suggestedMessage);
            context.put("step", "review_suggestion");
            return StepResult.continuing("Suggested commit message:\n" + suggestedMessage, context,
                    "Do you want to use this commit message? (yes/no/edit)");
        } catch (LLMException | IllegalStateException e) {
            DebugLogger.getInstance().error(
                    "CommitCommand", "AI commit message suggestion failed", e);
            OutputFormatter.printWarning("Could not generate suggestion: " + e.getMessage());
            return askForMessage(context);
        }
    }

    /**
     * Takes the person's verdict on the suggestion: use it, edit it, or write their own.
     *
     * @param context the dialogue's context, holding the suggestion
     * @param answer  the person's verdict
     * @param proceed runs the next step once this one has set it
     * @return the step's result
     */
    StepResult review(Map<String, Object> context, String answer, Supplier<StepResult> proceed) {
        if (answer == null) {
            return StepResult.failure(
                    "No response provided for commit-message review, cancelled", context);
        }
        String response = answer.toLowerCase();
        if (response.contains("yes")) {
            context.put("commitMessage", context.get("suggestedMessage"));
            context.put("step", "check_staging");
            return proceed.get();
        }
        if (response.contains("edit")) {
            context.put("step", "edit_suggestion");
            return StepResult.continuing("", context,
                    "Please provide your edited version of the commit message:");
        }
        return askForMessage(context);
    }

    /**
     * Takes the message the person typed, whether their own or their edit of the suggestion.
     *
     * @param context the dialogue's context
     * @param answer  the message typed
     * @param proceed runs the next step once this one has set it
     * @return the step's result
     */
    StepResult take(Map<String, Object> context, String answer, Supplier<StepResult> proceed) {
        if (answer == null || answer.trim().isEmpty()) {
            return StepResult.failure("No commit message provided, cancelled", context);
        }
        context.put("commitMessage", answer.trim());
        context.put("step", "check_staging");
        return proceed.get();
    }

    /** Asks the model for a generic commit message, since the diff is not at hand. */
    private String requestSuggestion() {
        String systemPrompt =
                "You are a helpful assistant that suggests clear, concise git commit messages. " +
                "Follow conventional commit format when appropriate (feat:, fix:, docs:, etc.).";
        String userPrompt =
                "The user is about to commit code changes. Suggest a clear, generic commit message that they can customize. " +
                "Examples: 'feat: add new feature', 'fix: resolve bug in component', 'docs: update README'";
        return completions.complete(new PromptData(systemPrompt, userPrompt), new HashMap<>());
    }

    private static StepResult askForMessage(Map<String, Object> context) {
        context.put("step", "get_message");
        return StepResult.continuing("", context, MESSAGE_PROMPT);
    }
}
