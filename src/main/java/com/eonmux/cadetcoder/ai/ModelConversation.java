package com.eonmux.cadetcoder.ai;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The session the model's requests belong to, as the completions see it: the id a gateway routes
 * them by, where the model's own turns are recorded, and the pictures the person's current turn
 * brought.
 *
 * <p>Immutable as a holder; the first two parts read the run's session when they are used, and the
 * attachments are thread-safe.</p>
 *
 * @param sessionId   the id of the run's session, which a gateway that routes by conversation is
 *                    sent
 * @param modelsTurns records one of the model's replies in the session's conversation
 * @param attachments the pictures the person's current turn brought, which its first request
 *                    carries
 */
public record ModelConversation(Supplier<String> sessionId, Consumer<String> modelsTurns,
                                PromptAttachments attachments) {

    /**
     * Refuses a missing part, which a completion would otherwise fail on when it answered.
     *
     * @param sessionId   the id of the run's session
     * @param modelsTurns records the model's replies
     * @param attachments the pictures the person's current turn brought
     */
    public ModelConversation {
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(modelsTurns, "modelsTurns");
        Objects.requireNonNull(attachments, "attachments");
    }
}
