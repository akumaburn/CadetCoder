package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.harness.budget.BudgetLimits;
import com.eonmux.cadetcoder.harness.run.RunOutcome;
import com.eonmux.cadetcoder.harness.run.RunRequest;

import com.eonmux.cadetcoder.ui.CommandUsage;
import java.util.Map;

/**
 * Runs the whole task under the agent harness and reports what it came to.
 *
 * <h2>Why this is one step and not a loop of them</h2>
 *
 * <p>{@link IterativeExecutor} drives a step at a time because the classic loop needs a turn of the
 * crank per model reply. The harness owns its own loop, its ledger and its commit gate, and a driver
 * that took one deliberation at a time would have to hold that state between calls -- in the step
 * context, where a resumed session or a second invocation would find half of it. So the run happens
 * here, on this thread, and what comes back is the ending.</p>
 *
 * <h2>Why the thread matters</h2>
 *
 * <p>{@code CommandRegistry} runs an interruptible command on its own thread and interrupts that
 * thread when the user presses Ctrl-C. The harness is given {@code RunStop.whenThreadInterrupted},
 * so a run called off here stops at its next turn with its ledger whole rather than being abandoned
 * mid-commit.</p>
 *
 * <p>Thread-safe as far as this class goes: it holds no state of its own between runs.</p>
 */
final class AgentHarnessStep {

    /** The context key for the directory of the harness run's record. */
    static final String RUN_RECORD = "runRecord";

    private final AgentCommand agent;

    /**
     * @param agent the command whose request is put to the harness; see
     *              {@link AgentCommand#underTheHarness(RunRequest, AgentHarness.Verbosity,
     *              QueuedMessages.Conversation, java.util.function.Consumer)}
     */
    AgentHarnessStep(AgentCommand agent) {
        this.agent = agent;
    }

    /**
     * Runs the task, and records where the run's record is whatever it came to.
     *
     * @param context the run's context
     * @param task    what the run is asked to do
     * @return what the run came to
     * @throws RuntimeException the failure that cut the run short; the record was noted before
     *                          the run started
     */
    StepResult run(Map<String, Object> context, String task) {
        RunOutcome outcome = agent.underTheHarness(
                requestFor(context, task), verbosityOf(context), QueuedMessages.in(context),
                record -> context.put(RUN_RECORD, record.directory().toString()));
        return ended(context, outcome);
    }

    /** How much of the run the terminal shows, as the run's options asked for it. */
    private static AgentHarness.Verbosity verbosityOf(Map<String, Object> context) {
        return Boolean.TRUE.equals(context.get("verboseMode")) ? AgentHarness.Verbosity.VERBOSE
                                                               : AgentHarness.Verbosity.QUIET;
    }

    /**
     * What the run is asked for.
     *
     * <p>The allowance is read with a default rather than a cast: a context is a map, and the one
     * thing a run must not do with an allowance it cannot find is invent one. Absent means nobody set
     * a bound.</p>
     */
    private static RunRequest requestFor(Map<String, Object> context, String task) {
        BudgetLimits allowance = context.get("budget") instanceof BudgetLimits asked
                                 ? asked : BudgetLimits.unlimited();
        return RunRequest.here(task)
                         .checkedBy((String) context.get("goalCheck"))
                         .spending(allowance);
    }

    /**
     * What a run that came to an end is reported as.
     *
     * <p>A run somebody called off is reported as taken back rather than as failed, so that the whole
     * command answers 130 whichever loop was driving it.</p>
     */
    private static StepResult ended(Map<String, Object> context, RunOutcome outcome) {
        context.put("step", "harness_finished");
        context.put(RUN_RECORD, outcome.record().directory().toString());
        if (outcome.exitCode() == RunOutcome.CALLED_OFF) {
            return StepResult.interrupted(reported(outcome), context);
        }
        return outcome.exitCode() == RunOutcome.FINISHED
               ? StepResult.success(reported(outcome), context)
               : StepResult.failure(reported(outcome), context);
    }

    /**
     * What the run came to, and what to type to read the record it left.
     *
     * <p>The record is the point of running under the harness, and a path printed on its own is not
     * an invitation to open it. The line is spelled for the surface the reader is on, so it can be
     * used where it is read.</p>
     */
    private static String reported(RunOutcome outcome) {
        return outcome.render() + System.lineSeparator()
               + CommandUsage.render("runs show " + outcome.record().name()) + " opens it.";
    }
}
