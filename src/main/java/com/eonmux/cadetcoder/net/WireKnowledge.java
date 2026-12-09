package com.eonmux.cadetcoder.net;

import java.util.Objects;

/**
 * What a wire is told about the prompts it carries and the models it carries them to.
 *
 * <p>A wire shapes a request for one provider's API, and two of its choices depend on things only
 * the layer above knows: where the opening every loop's system prompt shares ends, which is where a
 * cache marker belongs, and the output ceiling the provider publishes for a model, which a wire
 * that cannot be told "no limit" has to send. Two more depend on what earlier requests learned:
 * which models refused a cache marker, and which refused to stream. Those are kept for the run, and
 * every wire built with this knowledge shares them, so a backend built after a refusal does not
 * meet it again.</p>
 *
 * <p>Immutable as a holder, and thread-safe as its parts are.</p>
 *
 * @param opening   where a system prompt's shared opening ends
 * @param ceilings  the output ceiling to send when the request names none
 * @param caching   which models refused a cache marker, and whether a request should carry one
 * @param streaming which models refused to stream, and whether a request should ask for a stream
 */
public record WireKnowledge(SystemPromptOpening opening, RequiredOutputCeiling ceilings,
                            PromptCachePolicy caching, StreamRefusals streaming) {

    /**
     * Refuses a missing part, which a wire would otherwise fail on at its first request.
     *
     * @param opening   where a system prompt's shared opening ends
     * @param ceilings  the output ceiling to send when the request names none
     * @param caching   which models refused a cache marker
     * @param streaming which models refused to stream
     */
    public WireKnowledge {
        Objects.requireNonNull(opening, "opening");
        Objects.requireNonNull(ceilings, "ceilings");
        Objects.requireNonNull(caching, "caching");
        Objects.requireNonNull(streaming, "streaming");
    }

    /**
     * Knowledge of nothing: no prompt is split for the cache, the ceiling sent is the one no
     * current API refuses, and no model is yet known to refuse anything.
     *
     * @return the knowledge, with memories of refusals of its own
     */
    public static WireKnowledge none() {
        return new WireKnowledge(SystemPromptOpening.NONE,
                                 (provider, model, vendor) -> OutputBudget.ASSUMED_CEILING,
                                 new PromptCachePolicy(), new StreamRefusals());
    }
}
