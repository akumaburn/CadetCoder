package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.ai.templates.ChatTemplateRegistry;
import com.eonmux.cadetcoder.net.WireKnowledge;

import java.util.Objects;

/**
 * What a client shapes a request with before it goes out: the chat templates a local model is
 * prompted in, which images a model reads, and what the wire is told about the prompt and the
 * model.
 *
 * <p>Immutable, and thread-safe as its parts are.</p>
 *
 * @param templates the chat templates a prompt is formatted in by name
 * @param images    which images a provider and model can take
 * @param wire      where a system prompt's shared opening ends, and the output ceiling a wire that
 *                  needs one sends
 */
public record RequestShaping(ChatTemplateRegistry templates, ImageChannel images, WireKnowledge wire) {

    /**
     * Refuses a missing part, which the first request would otherwise fail on.
     *
     * @param templates the chat templates
     * @param images    which images a provider and model can take
     * @param wire      what the wire is told
     */
    public RequestShaping {
        Objects.requireNonNull(templates, "templates");
        Objects.requireNonNull(images, "images");
        Objects.requireNonNull(wire, "wire");
    }
}
