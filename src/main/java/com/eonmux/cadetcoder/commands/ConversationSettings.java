package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.ModelAccess;
import com.eonmux.cadetcoder.ai.StandInAnswer;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.config.CompactionConfig;
import com.eonmux.cadetcoder.security.PermissionModes;
import com.eonmux.cadetcoder.util.Ticker;

import java.time.Clock;
import java.util.Objects;

/**
 * The settings a conversation with the model is held to: the model, which sets the window its
 * prompts are measured against and whether a run is driven to the end; when its transcript is
 * folded; the permission mode, which says who answers a question nobody is there to answer; the
 * session the conversation is recorded in; and the clock and the ticker it is timed on.
 *
 * <p>Immutable as a holder; the sections it holds are the run's own, and are read again on every
 * turn so a change takes effect on the next one.</p>
 *
 * @param model       the model: its settings, the service requests are put through, the prompt
 *                    templates and the prompt budget
 * @param compaction  the compaction settings
 * @param permissions the run's permission modes
 * @param session     the session the conversation is recorded in, and the person's queued lines
 * @param clock       the moments a run records: when it began, ended and was interrupted
 * @param ticker      what a run's time allowance and the parser's wait after repeated failures are
 *                    measured on
 */
public record ConversationSettings(ModelAccess model,
                                   CompactionConfig compaction,
                                   PermissionModes permissions,
                                   ConversationSession session,
                                   Clock clock,
                                   Ticker ticker) {

    /**
     * Refuses a missing part, which a run would otherwise fail on at its first turn.
     *
     * @param model       the model
     * @param compaction  the compaction settings
     * @param permissions the run's permission modes
     * @param session     the session the conversation is recorded in
     * @param clock       the moments a run records
     * @param ticker      what a run's time allowance and the parser's wait are measured on
     */
    public ConversationSettings {
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(compaction, "compaction");
        Objects.requireNonNull(permissions, "permissions");
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(clock, "clock");
        Objects.requireNonNull(ticker, "ticker");
    }

    /** @return the AI settings: the model, its windows and its request defaults */
    public AiConfig ai() {
        return model.ai();
    }

    /**
     * @return what answers a question in the person's place when the permission mode says the
     *         model does, shown what the person asked for in the session
     */
    public StandInAnswer standIn() {
        return new StandInAnswer(permissions, session.requests(), model.completions());
    }
}
