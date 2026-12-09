package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.harness.run.RunOutcome;
import com.eonmux.cadetcoder.harness.run.RunRecord;
import com.eonmux.cadetcoder.harness.run.RunRequest;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * Runs one agent request under the harness.
 *
 * <p>Declared here, where {@link AgentCommand} needs it, and implemented by the harness, which
 * itself acts through these commands; the composition root joins the two. A run is built per
 * request rather than kept: a reused one would carry the first run's ledger, budget and commit gate
 * into the second.</p>
 *
 * <p>Implementations hold no run state of their own, so one serves every agent and every worker at
 * once.</p>
 */
@FunctionalInterface
public interface AgentHarness {

    /**
     * Runs one task to whatever end it reaches.
     *
     * @param request what was asked for
     * @param binding what the run acts through and how it is shown
     * @return what it came to, and where the evidence for that is
     */
    RunOutcome run(RunRequest request, Binding binding);

    /** How much of a run the terminal shows. */
    enum Verbosity {
        /** What the agent does, without its reasoning. */
        QUIET,
        /** The agent's reasoning and every answer in full. */
        VERBOSE
    }

    /**
     * What one run is bound to.
     *
     * @param commands     what the agent acts through
     * @param settings     the settings the run is held to
     * @param verbosity    how much of the run the terminal shows
     * @param conversation where the messages the person sends while the run goes on come from
     * @param recordKept   told where the run keeps its record, before the run starts, so the
     *                     record of a run that ends on an exception can still be found
     */
    record Binding(CommandRegistry commands, HarnessSettings settings, Verbosity verbosity,
                   QueuedMessages.Conversation conversation, Consumer<RunRecord> recordKept) {

        public Binding {
            Objects.requireNonNull(commands, "commands");
            Objects.requireNonNull(settings, "settings");
            Objects.requireNonNull(verbosity, "verbosity");
            Objects.requireNonNull(conversation, "conversation");
            Objects.requireNonNull(recordKept, "recordKept");
        }
    }
}
