package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.ai.metrics.ReportedUsage;
import com.eonmux.cadetcoder.ai.metrics.TokenCalibration;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.net.LLMContextOverflowException;

import java.util.Objects;
import java.util.OptionalLong;

/**
 * Feeds what a provider counted for a request back into the model's ratio of characters to tokens.
 *
 * <p>A request that carries a picture teaches nothing, because the picture's tokens have no
 * characters in the prompt.</p>
 *
 * <p>Immutable; {@link TokenCalibration} and {@link ReportedUsage} hold what it reads and writes.</p>
 */
final class TokenRatioFeedback {

    /** The run's ratios, which the requests teach. */
    private final TokenCalibration calibration;

    /** The model, as {@link PromptSize#modelOf} names it. */
    private final String           model;

    /**
     * @param calibration the run's ratios, which the requests teach
     * @param model       the model the request goes to, as {@link PromptSize#modelOf} names it
     */
    TokenRatioFeedback(TokenCalibration calibration, String model) {
        this.calibration = Objects.requireNonNull(calibration, "calibration");
        this.model       = model;
    }

    /**
     * Sets the model's ratio from what its provider counted.
     *
     * <p>Read from the latest attempt alone: each attempt sends the same prompt, and the request's
     * total counts it once per attempt.</p>
     *
     * @param request what was sent
     */
    void learnFromAnswer(PromptData request) {
        if (request.hasImages()) {
            return;
        }
        ReportedUsage.latestAttempt().ifPresent(usage -> calibration.observe(
                model, charactersSent(request), usage.inputTokens()));
    }

    /**
     * Lowers the model's ratio to what a refusal for length implies.
     *
     * @param request what was refused
     * @param tooLong the refusal, with the fewest tokens the provider counted
     */
    void learnFromRefusal(PromptData request, LLMContextOverflowException tooLong) {
        if (!request.hasImages()) {
            calibration.observeAtLeast(model, charactersSent(request), tooLong.promptTokens());
        }
    }

    /**
     * The prompt's size as the provider counted it on the latest attempt; read before
     * {@link ReportedUsage#take()} clears it.
     *
     * @return the count, or empty when the provider reported none, and the estimate stands in
     */
    static OptionalLong promptTokensOfOneAttempt() {
        return ReportedUsage.latestAttempt().map(usage -> OptionalLong.of(usage.inputTokens()))
                            .orElse(OptionalLong.empty());
    }

    private static long charactersSent(PromptData request) {
        String system = request.getSystemPrompt();
        String user   = request.getUserPrompt();
        return (system == null ? 0L : system.length()) + (user == null ? 0L : user.length());
    }
}
