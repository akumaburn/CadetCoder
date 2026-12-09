package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.RecentRequests;
import com.eonmux.cadetcoder.jobs.BackgroundWork;
import com.eonmux.cadetcoder.session.SessionStore;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * The session a conversation with the model is recorded in, the lines the person queues for it
 * while it runs, and the work the session has going beside it.
 *
 * <p>The session is opened the first time a turn needs it, so a command that never talks to the
 * model leaves it alone.</p>
 *
 * <p>Immutable as a holder; what it holds is the run's own, and thread-safe.</p>
 *
 * @param sessions   the run's session, opened on first use
 * @param queued     the lines the person sent from the shell while a command was running
 * @param requests   what the person asked for in the session, read without opening it
 * @param background the session's timers, jobs and workers, which every prompt is told about
 */
public record ConversationSession(Supplier<SessionStore> sessions, QueuedMessages queued,
                                  RecentRequests requests, BackgroundWork background) {

    /**
     * Refuses a missing part, which a run would otherwise fail on at its first turn.
     *
     * @param sessions   the run's session
     * @param queued     the person's queued lines
     * @param requests   what the person asked for
     * @param background the session's timers, jobs and workers
     */
    public ConversationSession {
        Objects.requireNonNull(sessions, "sessions");
        Objects.requireNonNull(queued, "queued");
        Objects.requireNonNull(requests, "requests");
        Objects.requireNonNull(background, "background");
    }

    /** @return the run's session, opened now if nothing opened it before */
    public SessionStore store() {
        return sessions.get();
    }

    /**
     * @return the session's id, read when asked, which a gateway that routes by conversation is
     *         sent
     */
    public Supplier<String> sessionId() {
        return () -> sessions.get().getCurrentSessionId();
    }
}
