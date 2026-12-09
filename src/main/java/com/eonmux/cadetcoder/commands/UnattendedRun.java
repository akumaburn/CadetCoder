package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.ExitCode;

import java.util.Map;
import java.util.OptionalInt;

/**
 * Steps a command that has nothing to ask and nobody to ask it, reporting what each step says.
 *
 * <p>Not thread-safe: one is made for one run, which takes its steps on one thread.</p>
 */
final class UnattendedRun {

    private final IterativeCommand    command;
    private final Map<String, Object> context;

    /**
     * @param command the command to step
     * @param context the run's context, which each step's context is merged into
     */
    UnattendedRun(IterativeCommand command, Map<String, Object> context) {
        this.command = command;
        this.context = context;
    }

    /**
     * Steps the command until it completes, stops moving, or uses up the iterations it was given.
     *
     * @param args          the command's arguments, handed to every step as they are
     * @param maxIterations the most steps to take
     * @return the exit code
     */
    int run(String[] args, int maxIterations) {
        IterationProgressGuard guard = new IterationProgressGuard();
        for (int iteration = 0; iteration < maxIterations; iteration++) {
            IterativeCommand.StepResult result = command.executeStep(args, context, null);
            OptionalInt                 ended  = report(result);
            if (ended.isPresent()) {
                return ended.getAsInt();
            }
            // Only a non-blank output is judged for repetition. There is no model here to nudge, so
            // the guard can only stop the run -- and a step that advances internal state while
            // reporting nothing would otherwise look identical to one that is stuck.
            String output = result.getOutput();
            if (output != null && !output.isBlank()) {
                guard.record(output);
                if (guard.isStuck()) {
                    StepOutput.reportNoProgress(guard);
                    return 1;
                }
            }
            context.putAll(result.getContext());
        }
        return IterativeExecutor.stoppedAtCeiling(maxIterations);
    }

    /**
     * Shows what a step said, and how the run ends when the step ended it.
     *
     * @return the exit code, or empty when the run goes on
     */
    private static OptionalInt report(IterativeCommand.StepResult result) {
        String output = result.getOutput();
        if (output != null && !output.isEmpty()) {
            OptionalInt ended = said(result, output);
            if (ended.isPresent()) {
                return ended;
            }
        }
        if (!result.isComplete()) {
            return OptionalInt.empty();
        }
        // An interruption with nothing to say still ended the run: saying it is only for the ones
        // that said something.
        if (result.isInterrupted()) {
            return OptionalInt.of(ExitCode.INTERRUPTED);
        }
        return OptionalInt.of(result.isError() ? ExitCode.FAILED : ExitCode.OK);
    }

    /**
     * Shows what a step said, in the voice its outcome calls for.
     *
     * @return the exit code when what it said ends the run, otherwise empty
     */
    private static OptionalInt said(IterativeCommand.StepResult result, String output) {
        if (result.isError()) {
            OutputFormatter.printError(output);
            return OptionalInt.of(ExitCode.FAILED);
        }
        if (result.isInterrupted()) {
            OutputFormatter.printWarning(output);
            return OptionalInt.of(ExitCode.INTERRUPTED);
        }
        if (result.isComplete()) {
            OutputFormatter.printSuccess(output);
        } else {
            // A step that would normally prompt the user. There is nobody to answer, so its
            // diagnostic (e.g. "File not found: ...") is shown rather than dropped.
            OutputFormatter.printInfo(output);
        }
        return OptionalInt.empty();
    }
}
