package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.prompts.PromptTemplateEngine;

import java.util.Objects;

/**
 * What a command needs to talk to the model: the settings that name it, the service every request
 * is put through, the prompt templates requests are written from, and how much of the model's
 * window a prompt may take.
 *
 * <p>Immutable as a holder; the AI settings are the run's own and are read again on every request,
 * and the services are thread-safe.</p>
 *
 * @param ai          the AI settings: the model, its windows and its request defaults
 * @param completions puts each request to the model
 * @param prompts     the prompt templates, the person's own over the built-in ones
 * @param budget      how many tokens a prompt may take
 */
public record ModelAccess(AiConfig ai, CompletionService completions,
                          PromptTemplateEngine prompts, PromptBudget budget) {

    /**
     * Refuses a missing part, which the first request would otherwise fail on.
     *
     * @param ai          the AI settings
     * @param completions puts each request to the model
     * @param prompts     the prompt templates
     * @param budget      how many tokens a prompt may take
     */
    public ModelAccess {
        Objects.requireNonNull(ai, "ai");
        Objects.requireNonNull(completions, "completions");
        Objects.requireNonNull(prompts, "prompts");
        Objects.requireNonNull(budget, "budget");
    }

    /** @return the operating principles, written from the prompt templates */
    public SystemPromptProvider principles() {
        return new SystemPromptProvider(prompts);
    }
}
