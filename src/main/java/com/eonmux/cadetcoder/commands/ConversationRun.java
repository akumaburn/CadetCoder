package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.CompletionService;
import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.ExitCode;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The back-and-forth of one run: a step, then whoever it is addressed to, then the next step.
 *
 * <h2>Why the progress guard is here</h2>
 *
 * <p>It is the executor's backstop: the commands it drives do not all propose actions, so
 * {@link ActionLoopGuard} -- which watches actions -- does not apply to them, and there is no
 * iteration ceiling by default. One guard and one compactor per run: their history describes this
 * run and no other.</p>
 *
 * <h2>Why the model's reply is not echoed</h2>
 *
 * <p>For a command that acts on it (chat, agent) the reply is an ACTION block whose command,
 * arguments and reason are already rendered, readably, by the step that runs it. For a command
 * whose reply IS the answer, {@link #finished} prints it. Either way the full text is recorded in
 * the session history, by {@link CompletionService}, and in the debug log.</p>
 *
 * <p>Not thread-safe: one is made for one run, whose turns are taken one at a time.</p>
 */
final class ConversationRun {

    private final IterativeCommand            command;
    private final Map<String, Object>         context;
    private final UserAsk                     ask;
    private final QueuedMessages.Conversation queued;
    private final IterationProgressGuard      guard = new IterationProgressGuard();
    private final RunTranscript               transcript;
    private final TranscriptCompactor         compactor;
    private final ModelTurn                   model;

    /**
     * @param command   the command to drive
     * @param context   the run's context, carrying its transcript and its message queue
     * @param ask       how the person at the terminal is asked
     * @param settings  the model, and the settings the conversation with it is held to
     */
    ConversationRun(IterativeCommand command, Map<String, Object> context, UserAsk ask,
                    ConversationSettings settings) {
        this.command    = command;
        this.context    = context;
        this.ask        = ask;
        this.queued     = QueuedMessages.in(context);
        this.transcript = RunTranscript.of(context);
        this.compactor  = TranscriptCompactor.forRun(IterativeExecutor.sessionEntries(context),
                                                     entries().size(), settings.model(),
                                                     settings.compaction());
        this.model      = new ModelTurn(settings, command, guard, compactor);
    }

    /**
     * Runs the conversation to its end.
     *
     * @param args          the command's arguments, handed to every step as they are
     * @param initialPrompt what the first turn asks, or {@code null} or empty to start from a step
     * @param maxIterations the most turns to take
     * @return the exit code
     */
    int run(String[] args, String initialPrompt, int maxIterations) {
        boolean opens       = initialPrompt != null && !initialPrompt.isEmpty();
        String  llmResponse = null;
        int     iteration   = 0;
        while (iteration < maxIterations) {
            iteration++;
            String                      previous = llmResponse;
            IterativeCommand.StepResult step     = iteration == 1 && opens
                    ? keepingItsTurn(() -> IterativeCommand.StepResult.continuing("", context,
                                                                           initialPrompt))
                    : keepingItsTurn(() -> takeAStep(args, previous));
            if (step.isComplete()) {
                return finished(step);
            }
            String nextPrompt = step.getNextPrompt();
            if (nextPrompt == null || nextPrompt.isEmpty()) {
                OutputFormatter.printWarning("No next prompt provided, ending execution");
                return 1;
            }
            llmResponse = answer(step, iteration, nextPrompt);
            if (stoppedMoving(llmResponse)) {
                return 1;
            }
        }
        return IterativeExecutor.stoppedAtCeiling(maxIterations);
    }

    /**
     * Takes a step, and keeps whatever turn it sent of its own: that turn carries the request, as
     * chat's first analysis does.
     */
    private IterativeCommand.StepResult keepingItsTurn(Supplier<IterativeCommand.StepResult> step) {
        int                         before = entries().size();
        IterativeCommand.StepResult result = step.get();
        compactor.keepEntries(before, entries().size());
        return result;
    }

    /** Records the turn's answer, and says when the run has stopped moving. */
    private boolean stoppedMoving(String llmResponse) {
        guard.record(llmResponse);
        if (guard.isStuck()) {
            StepOutput.reportNoProgress(guard);
            return true;
        }
        DebugLogger.getInstance().debug("IterativeExecutor", "LLM response: " + llmResponse);
        return false;
    }

    private List<String> entries() {
        return transcript.entries();
    }

    /**
     * Runs one step and shows what it said.
     *
     * <p>The output is collapsed rather than dropped when command output is hidden. In the shell it
     * is sent whole, between the markers {@link com.eonmux.cadetcoder.ui.CollapsedOutput} defines,
     * so clicking the result opens it. Where nothing can open it the head is kept and the rest is
     * counted: a step's output is not all noise, because an intermediate step reports its own
     * diagnostics here ("File not found", "No suggestion type specified", "Format error attempt 1"),
     * and those lead the message. See {@link StepOutput#printForConsole}.</p>
     *
     * <p>A COMPLETING step is not printed here. Its output is the answer, and {@link #finished}
     * renders it -- once, as prose. It is printed as lines rather than as a fenced code block: a
     * step's output is console text, and a bare fence renders in the shell as a block labelled
     * "code".</p>
     */
    private IterativeCommand.StepResult takeAStep(String[] args, String llmResponse) {
        IterativeCommand.StepResult result = command.executeStep(args, context, llmResponse);
        if (!result.isComplete() && result.getOutput() != null && !result.getOutput().isEmpty()) {
            StepOutput.printForConsole(result.getOutput());
        }
        return result;
    }

    /**
     * Records what the step said, and puts its prompt to whoever it is addressed to.
     *
     * <p>The transcript is put back into the context AFTER the step's context is merged. The
     * executor owns it and only ever appends to it; a step whose context carried another under the
     * same key would otherwise swap it in, the rendered prompt would rewind, and every following
     * request would miss the cache.</p>
     *
     * @return the answer, which the transcript now ends with; {@code null} when there was none
     */
    private String answer(IterativeCommand.StepResult step, int iteration, String nextPrompt) {
        context.putAll(step.getContext());
        context.put(RunTranscript.KEY, transcript);
        int turnFrom = entries().size();
        recordTurn(step, nextPrompt);
        // getUserInput opens its own "User Input Required" sub-header, so none is announced here.
        String reply = ask.requiresUserInput(step)
                       ? ask.getUserInput(nextPrompt, step.getOutput())
                       : fromTheModel(iteration, nextPrompt, turnFrom);
        // Recorded as soon as it arrives, so a step that sends a turn of its own -- chat's first
        // analysis -- appends after the reply that led to it rather than before.
        if (reply != null) {
            entries().add(RunTranscript.replyEntry(reply));
        }
        return reply;
    }

    /**
     * Puts the turn to the model. The step is done and the model is next: the moment a message the
     * person sent while it ran joins the conversation, after the step it waited for.
     */
    private String fromTheModel(int iteration, String nextPrompt, int turnFrom) {
        for (String message : queued.take()) {
            entries().add(RunTranscript.userEntry(message));
        }
        String reply = model.ask(iteration, nextPrompt, entries(), turnFrom);
        queued.delivered();
        return reply;
    }

    /**
     * Appends what a step produced to the transcript. The reply the step acted on is already there.
     *
     * <p>The step's output and the next prompt often carry the SAME command output: the chat loop
     * builds one string that embeds it and another that embeds it again. The condensed form is used
     * only when the next prompt provably already contains the body, so nothing can be lost.</p>
     */
    private void recordTurn(IterativeCommand.StepResult step, String nextPrompt) {
        entries().add("System: " + StepOutput.condenseForTranscript(step.getOutput(), nextPrompt));
        entries().add("Next prompt: " + nextPrompt);
    }

    /**
     * Ends a run on the step that completed it, keeping what its last step knew in the context the
     * run ends with.
     *
     * <p>An explicit (or heuristically-detected) failure exits non-zero. The completing step is not
     * echoed anywhere else, so the reason is reported here. A step that was taken back is asked
     * about before the success path, because it IS "not an error" and would otherwise be reported,
     * and exited, as work that finished.</p>
     *
     * @return the exit code
     */
    private int finished(IterativeCommand.StepResult step) {
        context.putAll(step.getContext());
        context.put(RunTranscript.KEY, transcript);
        String output = step.getOutput();
        if (step.isError()) {
            if (output != null && !output.isBlank()) {
                OutputFormatter.printError(output.trim());
            }
            return ExitCode.FAILED;
        }
        if (step.isInterrupted()) {
            if (output != null && !output.isBlank()) {
                OutputFormatter.printWarning(output.trim());
            }
            return ExitCode.INTERRUPTED;
        }
        StepOutput.reportCompletion(StepOutput.extractAnswer(output));
        return ExitCode.OK;
    }
}
