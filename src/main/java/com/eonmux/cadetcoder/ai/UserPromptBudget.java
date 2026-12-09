package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.config.AiConfig;

/**
 * How much of a request's token budget the user half may spend, and the cuts that keep it there.
 *
 * <p>The budget is for the whole request, and the system half is sent with the principles in
 * front of it. A fixed 500 tokens cannot stand in for both the system half and the reply: the
 * principles alone are larger than that, and the reply can be thousands of tokens, so a prompt
 * cut to fit that guess is still too big to send.</p>
 *
 * <p>Immutable and thread-safe.</p>
 */
final class UserPromptBudget {

    /**
     * Share of the prompt budget the project context may occupy.
     *
     * <p>{@code CADET.md} is background, and the code the user asked about is the subject. Because
     * the context is appended before the files, an oversized one is not merely large -- it pushes
     * the files past the budget, and the cut to the budget then removes them, leaving a prompt that
     * describes the project and contains none of the code. A project document that has grown to
     * the size of the whole budget is not hypothetical: this repository's own reached it.</p>
     */
    private static final double PROJECT_CONTEXT_BUDGET_SHARE = 0.25;

    private final int                    userTokens;
    /** The AI settings, which name the model whose tokens are counted. */
    private final AiConfig ai;
    /** How many of the model's tokens a text takes. */
    private final PromptSize             size;

    /**
     * @param tokenBudget  the budget for the whole request, in tokens
     * @param systemPrompt the system half as it is sent, led by the principles
     * @param ai           the AI settings, which name the model whose tokens are counted
     * @param size         how many of the model's tokens a text takes
     */
    UserPromptBudget(int tokenBudget, String systemPrompt, AiConfig ai,
                     PromptSize size) {
        this.ai         = ai;
        this.size       = size;
        this.userTokens = Math.max(0, tokenBudget - size.tokens(ai, systemPrompt));
    }

    /**
     * Trims the project context to its share of the budget.
     *
     * @param context the project context document
     * @return the context, or its leading portion with a note saying what was left out
     */
    String boundProjectContext(String context) {
        if (context == null || context.isEmpty()) {
            return "";
        }
        int allowance = (int) (size.charsFor(userTokens, ai) * PROJECT_CONTEXT_BUDGET_SHARE);
        if (allowance <= 0 || context.length() <= allowance) {
            return context;
        }
        return context.substring(0, allowance)
               + "\n\n[Project context trimmed here to leave room for the code; see CADET.md for the rest.]";
    }

    /**
     * Cuts the user prompt's end off when the whole prompt would not fit the budget.
     *
     * <p>The opening, which holds the request, always stays. A prompt whose opening alone is over
     * the budget is sent as it is, and the provider's refusal says so.</p>
     *
     * @param prompt the user prompt
     * @param keep   how many leading characters stay whatever the budget
     * @return the prompt, or its leading part with a line that says it was cut
     */
    String cut(String prompt, int keep) {
        if (size.tokens(ai, prompt) <= userTokens) {
            return prompt;
        }
        // An exhausted budget yields a zero-length allowance, so the result is the marker alone
        // rather than a StringIndexOutOfBoundsException.
        int targetLength = Math.max(size.charsFor(userTokens, ai), keep);
        if (targetLength < prompt.length()) {
            return prompt.substring(0, targetLength) + "\n\n[Content truncated to fit token budget]";
        }
        return prompt;
    }
}
