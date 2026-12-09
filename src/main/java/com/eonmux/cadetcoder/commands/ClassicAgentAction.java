package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.parsing.CommandAliases;
import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.ui.CapturedRun;
import com.eonmux.cadetcoder.ui.CollapsedOutput;
import com.eonmux.cadetcoder.ui.CommandOutputVisibility;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.ProgramOutput;
import com.eonmux.cadetcoder.util.Ticker;

import java.util.Map;
import java.util.Objects;

/**
 * Runs the command the classic agent proposed, unless the loop guard refuses it, and records what
 * it did for the next prompt.
 *
 * <h2>Why the output is captured</h2>
 *
 * <p>The command's output is fed back to the model on the next step: the agent must be able to
 * reason about results, not just exit codes. It is captured per THREAD, not by swapping the
 * process-wide {@code System.out}: several of these run at once under a worker pool, and a global
 * swap would leave one worker restoring another worker's buffer.</p>
 *
 * <p>{@link ModelDispatch} is what makes the command the model's doing rather than the user's: it
 * marks the thread so {@code quit} ends the run instead of the session, and refuses a nested
 * {@code agent} or {@code chat} that would spawn loops until the stack or the budget ran out. Its
 * refusal is printed inside the capture, so the model reads it on the next step.</p>
 *
 * <p>Thread-safe as far as this class goes: it holds no state of its own between actions.</p>
 */
final class ClassicAgentAction {

    private final LoggingCommandSupport log;
    private final CommandRegistry       registry;
    /** What the time an action took is measured on. */
    private final Ticker                ticker;

    /**
     * @param log      where what ran, and what the guard refused, is recorded
     * @param registry the commands the run acts through
     * @param ticker   what the time an action took is measured on
     */
    ClassicAgentAction(LoggingCommandSupport log, CommandRegistry registry, Ticker ticker) {
        this.log      = log;
        this.registry = Objects.requireNonNull(registry, "registry");
        this.ticker   = Objects.requireNonNull(ticker, "ticker");
    }

    /**
     * Runs the action the model proposed, unless the loop guard refuses it.
     *
     * @param state   the run so far
     * @param context the run's context
     * @param action  what the model proposed
     * @return what the run came to, or {@code null} to take another turn
     */
    StepResult run(AgentState state, Map<String, Object> context, AgentAction action) {
        // The verb is canonicalized so the model's shell-execution synonyms (execute/exec/run)
        // dispatch to the shell runner "bash" rather than the script-file "execute" command, which
        // would resolve the shell string as a (missing) file path.
        String dispatchCommand = CommandAliases.canonicalize(action.command());

        ActionLoopGuard.Decision decision = state.getLoopGuard().check(dispatchCommand, action.args());
        if (decision.isBlocked()) {
            return refuseRepetition(state, context, decision);
        }
        // The run is about to do something, so uber mode's closing questions start again from the
        // first one; see AgentCompletionCheck.
        context.put("uberChecksPassed", 0);
        runAndRecord(state, dispatchCommand, action);
        return null;
    }

    /**
     * Refuses an action that cannot make progress, and tells the model why.
     *
     * <p>With no step ceiling, lack of progress is what ends the run: a model that keeps proposing
     * non-productive work after being told what repeated is stuck.</p>
     *
     * @return the failure that ends the run, or {@code null} to skip this action and take another turn
     */
    private StepResult refuseRepetition(AgentState state, Map<String, Object> context,
                                        ActionLoopGuard.Decision decision) {
        ActionLoopGuard guard = state.getLoopGuard();
        log.logWarning("Loop detection", decision.getReason());
        guard.recordBlocked();

        if (guard.isStuck()) {
            String message = "Stopping: " + guard.consecutiveBlocks()
                             + " proposed actions in a row made no progress ("
                             + decision.getReason() + ")";
            log.logWarning("Loop detection", message);
            OutputFormatter.printError(message);
            return StepResult.failure(message, context);
        }

        OutputFormatter.printWarning("Skipping repeated action: " + decision.getReason());
        context.put("loopGuidance", decision.getGuidance());
        return null;
    }

    /**
     * Runs one command, shows what it did, and records it for the next prompt.
     *
     * <p>Announced BEFORE it runs, as a sub-header so the shell opens a nested section for it -- the
     * same shape a chat action gets -- and after the loop guard, so a skipped action is never
     * announced as if it had run.</p>
     */
    private void runAndRecord(AgentState state, String dispatchCommand, AgentAction action) {
        String arguments = String.join(" ", action.args());
        log.logStep("Executing agent command", String.format("%s %s", dispatchCommand, arguments));
        OutputFormatter.printSubheader(CommandOutputVisibility.describe(dispatchCommand, arguments));

        long               started = ticker.nanos();
        CapturedRun.Result ran     = executeCommand(dispatchCommand, action.args());
        long               took    = ticker.since(started).toMillis();
        log.logPerformance("Agent command execution", took);

        String captured = ran.output();
        state.addExecutedAction(action, ran.exitCode(), captured);
        state.getLoopGuard().observe(dispatchCommand, action.args(),
                                     ActionLoopGuard.Result.ofExitCode(ran.exitCode()), captured);
        announceOutcome(state, new Ran(dispatchCommand, action, ran.exitCode(), took, captured));
    }

    /**
     * Runs a registry command with this thread's output captured, and echoes it when the user asked
     * to see command output (see {@link CommandOutputVisibility}). Printing it after the capture has
     * ended sends it wherever this thread's output belongs -- the terminal, or the enclosing
     * worker's transcript.
     */
    private CapturedRun.Result executeCommand(String command, String[] args) {
        CapturedRun.Result run = CapturedRun.of(
                () -> ModelDispatch.run(command, () -> registry.executeCommand(command, args)));
        if (CommandOutputVisibility.isVisible() && !run.output().isEmpty()) {
            ProgramOutput.print(run.output());
        }
        return run;
    }

    /**
     * One command that ran.
     *
     * @param dispatchCommand the canonical command
     * @param action          what the model proposed
     * @param exitCode        what the command returned
     * @param took            how long it took, in milliseconds
     * @param captured        what it printed
     */
    private record Ran(String dispatchCommand, AgentAction action, int exitCode, long took,
                       String captured) {

        boolean succeeded() {
            return exitCode == 0;
        }
    }

    /**
     * The ordered record of what ran, printed in BOTH visibility modes: with output shown it is the
     * only line that states the outcome and the position in the run.
     *
     * <p>The command is named in the announcement above, so the record restates it only when the
     * output stands between the two lines. The exit code rides along on the record rather than on
     * a line of its own, because the record already says the command failed.</p>
     */
    private void announceOutcome(AgentState state, Ran ran) {
        CommandOutputVisibility.Step step = new CommandOutputVisibility.Step(
                state.getCurrentStep(), ran.dispatchCommand(), String.join(" ", ran.action().args()),
                ran.succeeded(), ran.captured());
        String record = CommandOutputVisibility.isVisible()
                ? CommandOutputVisibility.summarize(step)
                : CommandOutputVisibility.summarizeOutcome(step);
        if (ran.succeeded()) {
            // A status, marked as one, and hidden until the result is opened.
            CollapsedOutput.hiding(() -> OutputFormatter.printSuccess(record));
            log.logStep("Agent command completed successfully", String.format(
                    "Command '%s' completed in %dms", ran.action().command(), ran.took()));
        } else {
            OutputFormatter.printWarning(record + "  exit " + ran.exitCode());
            log.logWarning("Agent command failed", String.format(
                    "Command '%s' failed with exit code: %d", ran.action().command(), ran.exitCode()));
        }
    }
}
