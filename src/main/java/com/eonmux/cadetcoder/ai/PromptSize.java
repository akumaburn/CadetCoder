package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.ai.metrics.TokenCalibration;
import com.eonmux.cadetcoder.config.AiConfig;

import java.util.Objects;

/**
 * How many of a model's own tokens a prompt takes, for deciding whether it fits the context window.
 *
 * <p>Measured with the ratio {@link TokenCalibration} has learned from the model's provider, so a
 * limit is reached when the model's own count reaches it. Each model is named the way
 * {@link ContextWindow} names it when it is the configured one, so the size and the window are
 * figures for the same model.</p>
 *
 * <p>Thread-safe as the ratios it reads are.</p>
 */
public final class PromptSize {

    /** The ratios the run's providers have counted, which every measure here reads. */
    private final TokenCalibration calibration;

    /** @param calibration the ratios the run's providers have counted, shared with what learns them */
    public PromptSize(TokenCalibration calibration) {
        this.calibration = Objects.requireNonNull(calibration, "calibration");
    }

    /**
     * @param ai the AI settings
     * @return the configured model's name for measuring, or {@code null} when none is set
     */
    public static String configuredModel(AiConfig ai) {
        if (ai.getModel() == null || ai.getModel().isBlank()) {
            return null;
        }
        return AiConfig.modelWindowKey(ai.getProvider(), ai.getModel());
    }

    /**
     * The name a request's model is measured under.
     *
     * @param chosen the model a caller named, or {@code null} for the configured one
     * @param ai     the AI settings, which name the configured one
     * @return the name
     */
    public static String modelOf(AIClient chosen, AiConfig ai) {
        return chosen == null ? configuredModel(ai) : chosen.getModelName();
    }

    /**
     * @param ai   the AI settings, which name the configured model
     * @param text the text to measure; {@code null} for none
     * @return its size in the configured model's tokens
     */
    public int tokens(AiConfig ai, String text) {
        return calibration.estimate(configuredModel(ai), text);
    }

    /**
     * @param tokens a size in the configured model's tokens
     * @param ai     the AI settings, which name the configured model
     * @return the characters that size covers, never fewer than none
     */
    public int charsFor(int tokens, AiConfig ai) {
        double chars = Math.max(0, tokens) * calibration.charsPerToken(configuredModel(ai));
        return (int) Math.min(Integer.MAX_VALUE, Math.floor(chars));
    }

    /**
     * @param model the model, as {@link #modelOf} names it
     * @param text  the text to measure; {@code null} for none
     * @return its size in that model's tokens
     */
    public int tokens(String model, String text) {
        return calibration.estimate(model, text);
    }
}
