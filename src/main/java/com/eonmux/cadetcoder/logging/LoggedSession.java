package com.eonmux.cadetcoder.logging;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * The run's session, as the session log sees it: the id its log is named after, and whether the
 * run changed its conversation.
 *
 * <p>Immutable as a holder; both parts read the session when they are asked.</p>
 *
 * @param id                the id of the run's session, which names the session log
 * @param changedSinceStart whether this run changed the conversation; answered without starting a
 *                          session that nothing else started
 */
public record LoggedSession(Supplier<String> id, BooleanSupplier changedSinceStart) {

    /** A run that has handed over no session: its log is named by the time, and nothing changed. */
    static final LoggedSession NONE = new LoggedSession(() -> null, () -> false);

    /**
     * Refuses a missing part, which the log would otherwise find only when it starts or ends.
     *
     * @param id                the id of the run's session
     * @param changedSinceStart whether this run changed the conversation
     */
    public LoggedSession {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(changedSinceStart, "changedSinceStart");
    }
}
