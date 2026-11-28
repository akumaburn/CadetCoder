package com.eonmux.cadetcoder.ai;

/**
 * How many tokens of prompt one request may carry.
 *
 * <p>The context window is the total a model accepts, and the reply it writes comes out of the
 * same allowance. The budget is therefore the window less room for the reply and less a margin for
 * the error of an estimate. Every place that sizes a prompt measures against this one figure, so
 * the chat loop, the classic agent, a restored session and a single-shot prompt all agree on what
 * fits.</p>
 */
public final class PromptBudget {

    /** Headroom left for estimator error, in tokens. */
    public static final int SAFETY_MARGIN_TOKENS = 512;

    /** Smallest input budget worth reasoning about. */
    public static final int MINIMUM_TOKENS = 1024;

    private PromptBudget() {
    }

    /**
     * The input budget a whole prompt, system half included, has to fit inside.
     *
     * @return the budget in tokens
     */
    public static int tokens() {
        int window = ContextWindow.tokens();
        return Math.max(MINIMUM_TOKENS, window - replyReserveTokens(window) - SAFETY_MARGIN_TOKENS);
    }

    /**
     * Room held back in the input window for a reply that has not been written yet.
     *
     * <p>Taken from {@link OutputWindow} rather than from {@code ai.maxTokens}. That setting is zero
     * by default, meaning no ceiling is sent, so reading it here would reserve nothing and let a
     * prompt grow into the whole window. The question the reserve asks is how much the model may
     * produce, which is what {@link OutputWindow} answers.</p>
     *
     * <p>Capped at half the window. A model whose published output limit is its whole context, which
     * several small local models report, would otherwise claim every token and leave the prompt the
     * floor.</p>
     *
     * @param window the input window in tokens
     * @return the reserve in tokens
     */
    public static int replyReserveTokens(int window) {
        return Math.min(OutputWindow.tokens(), Math.max(0, window / 2));
    }
}
