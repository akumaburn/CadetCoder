package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.ai.catalog.ModelCatalog;
import com.eonmux.cadetcoder.ai.metrics.TokenCalibration;
import com.eonmux.cadetcoder.config.AiConfig;

import java.util.Objects;

/**
 * How many tokens of prompt one request may carry.
 *
 * <p>The context window is the total a model accepts, and the reply it writes comes out of the
 * same allowance. The budget is therefore the window less room for the reply and less a margin for
 * the error of an estimate. Every place that sizes a prompt measures against this one figure, so
 * the chat loop, the classic agent, a restored session and a single-shot prompt all agree on what
 * fits.</p>
 *
 * <p>A prompt is measured against it in the model's own tokens, with the ratio its provider
 * counted; see {@link #size()}.</p>
 *
 * <p>Thread-safe, as the two windows and the measure it reads are.</p>
 */
public final class PromptBudget {

    /** Headroom left for estimator error, in tokens. */
    public static final int SAFETY_MARGIN_TOKENS = 512;

    /** Smallest input budget worth reasoning about. */
    public static final int MINIMUM_TOKENS = 1024;

    /** How many tokens the model accepts. */
    private final ContextWindow window;

    /** How many tokens the model may write. */
    private final OutputWindow output;

    /** How many of a model's tokens a prompt takes. */
    private final PromptSize   size;

    /**
     * @param window how many tokens the model accepts
     * @param output how many tokens the model may write
     * @param size   how many of a model's tokens a prompt takes, which the budget is spent in
     */
    public PromptBudget(ContextWindow window, OutputWindow output, PromptSize size) {
        this.window = Objects.requireNonNull(window, "window");
        this.output = Objects.requireNonNull(output, "output");
        this.size   = Objects.requireNonNull(size, "size");
    }

    /**
     * The budget of the models a catalog describes, measured with ratios no provider has counted.
     *
     * @param catalog what the providers publish about their models
     * @return the budget, over windows and ratios of its own
     */
    public static PromptBudget over(ModelCatalog catalog) {
        return new PromptBudget(new ContextWindow(catalog), new OutputWindow(catalog),
                                new PromptSize(new TokenCalibration()));
    }

    /** @return how many of a model's tokens a prompt takes, which the budget is spent in */
    public PromptSize size() {
        return size;
    }

    /** @return how many tokens the model accepts, which the budget is taken out of */
    public ContextWindow window() {
        return window;
    }

    /** @return how many tokens the model may write, which the budget holds room back for */
    public OutputWindow output() {
        return output;
    }

    /**
     * The input budget a whole prompt, system half included, has to fit inside.
     *
     * @param ai the AI settings, which name the model whose windows bound the prompt
     * @return the budget in tokens
     */
    public int tokens(AiConfig ai) {
        int accepted = window.tokens(ai);
        return Math.max(MINIMUM_TOKENS,
                        accepted - replyReserveTokens(accepted, ai) - SAFETY_MARGIN_TOKENS);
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
     * @param ai     the AI settings, which name the model whose output limit is reserved for
     * @return the reserve in tokens
     */
    public int replyReserveTokens(int window, AiConfig ai) {
        return Math.min(output.tokens(ai), Math.max(0, window / 2));
    }
}
