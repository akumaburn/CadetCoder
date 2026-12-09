package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.CompletionService;
import com.eonmux.cadetcoder.ai.SystemPromptProvider;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.jobs.BackgroundNotices;
import com.eonmux.cadetcoder.net.LLMContextOverflowException;
import com.eonmux.cadetcoder.ui.CollapsedOutput;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.util.HashMap;
import java.util.List;

/**
 * Puts one turn of a conversation run to the model: folds the transcript when the prompt would not
 * fit, renders it, and sends it.
 *
 * <h2>Whose system prompt</h2>
 *
 * <p>The command's own system prompt is preferred so every follow-up turn is held to the same
 * contract (command catalog and required action format) the command established on its first turn;
 * the generic one is the fallback for commands that provide none. A follow-up turn without the
 * catalog and the format invites unparseable output that ends the loop early.</p>
 *
 * <p>Not thread-safe: one is made for one run, whose turns are taken one at a time.</p>
 */
final class ModelTurn {

    private final CompletionService      completionService;
    /** The principles each turn's system prompt is sent led by, which count against the budget. */
    private final SystemPromptProvider   principles;
    private final IterativeCommand       command;
    private final IterationProgressGuard guard;
    private final TranscriptCompactor    compactor;
    /** The timers that came due and the jobs that ended or still run, told each turn. */
    private final BackgroundNotices      notices;

    /**
     * @param settings  the model, and the principles each turn's system prompt is sent led by; and
     *                  the session, whose timers and jobs each turn is told about
     * @param command   the command whose system prompt the turn is sent under
     * @param guard     the run's progress guard, which decides how freely the transcript is folded
     *                  and whether the turn carries a nudge
     * @param compactor the run's compactor
     */
    ModelTurn(ConversationSettings settings, IterativeCommand command, IterationProgressGuard guard,
              TranscriptCompactor compactor) {
        this.completionService = settings.model().completions();
        this.principles        = settings.model().principles();
        this.notices           = settings.session().background().notices();
        this.command           = command;
        this.guard             = guard;
        this.compactor         = compactor;
    }

    /**
     * Puts the turn to the model, folding once more and asking again if the provider refuses the
     * prompt as too long.
     *
     * @param iteration  which turn of the run this is, counting from 1
     * @param nextPrompt what the turn asks
     * @param transcript the run's transcript, which already ends with this turn's entries
     * @param turnFrom   where the entries of the turn being answered start in {@code transcript}
     * @return the model's reply
     */
    String ask(int iteration, String nextPrompt, List<String> transcript, int turnFrom) {
        // Marks where one iteration ends and the next begins, collapsed with the rest of the
        // bookkeeping: a number that counts turns says nothing about what the turn did. Named by
        // LoopPass, the only thing that knows whether this run is one pass of a loop.
        String opening = LoopPass.opening(iteration);
        CollapsedOutput.hiding(() -> OutputFormatter.printIteration(opening));

        String systemPrompt = systemPrompt();
        // The turn's entries are the newest, and a fold keeps them, so they are counted from the
        // end: a fold moves where they start.
        int    turnEntries  = transcript.size() - turnFrom;
        String composed     = principles.compose(systemPrompt);
        fold(transcript, composed, turnFrom);
        try {
            return send(systemPrompt, nextPrompt, transcript);
        } catch (LLMContextOverflowException tooLong) {
            return askedAgain(tooLong, new Turn(systemPrompt, composed, nextPrompt), transcript,
                              turnEntries);
        }
    }

    /**
     * One turn's prompts.
     *
     * @param system   the system prompt as the command gives it
     * @param composed the system prompt as it is sent, which counts against the budget
     * @param next     what the turn asks
     */
    private record Turn(String system, String composed, String next) {
    }

    /**
     * Folds once more on the provider's word, and asks again.
     *
     * <p>The provider's count decides, and it can exceed the estimate. One fold and one more
     * request; a second refusal ends the run as any other does.</p>
     *
     * @throws LLMContextOverflowException {@code tooLong}, when nothing more can be folded
     */
    private String askedAgain(LLMContextOverflowException tooLong, Turn turn,
                              List<String> transcript, int turnEntries) {
        String refit = compactor.fitAfterRefusal(transcript, turn.composed(),
                                                 transcript.size() - turnEntries);
        if (refit == null) {
            throw tooLong;
        }
        OutputFormatter.printInfo("The prompt was too long for the model. Context compacted: "
                                  + refit + ". Asking again.");
        return send(turn.system(), turn.next(), transcript);
    }

    /** The command's system prompt, or the generic one when it states none. */
    private String systemPrompt() {
        String own = command.getIterativeSystemPrompt();
        return own == null || own.isEmpty() ? genericSystemPrompt() : own;
    }

    /**
     * Folds the transcript if this prompt would not otherwise fit.
     *
     * <p>Done after the turn's entries are appended and BEFORE the prompt is rendered, so what is
     * measured is what would be sent -- and so the render is the only one. Refused while the guard
     * is seeing repeats, unless the prompt would not fit: rewriting history under a model that is
     * already going in circles removes the context that would let it notice.</p>
     */
    private void fold(List<String> transcript, String composed, int turnFrom) {
        String folded = guard.consecutiveRepeats() == 0
                        ? compactor.compactIfNeeded(transcript, composed, turnFrom)
                        : compactor.compactIfItWillNotFit(transcript, composed, turnFrom);
        if (folded != null) {
            OutputFormatter.printInfo("Context compacted: " + folded + ".");
        }
    }

    /**
     * Renders the turn and sends it.
     *
     * <p>Rendered after any compaction. The retry nudge and any notice that has come due are
     * appended to the rendered string and never enter the transcript, so they are added last -- a
     * re-render after them would drop them. A notice that went out with a prompt that never arrived
     * is owed again rather than lost: being told is the whole point of having set the timer, and of
     * having been left to get on with something while the job ran.</p>
     *
     * @return the model's reply
     */
    private String send(String systemPrompt, String nextPrompt, List<String> transcript) {
        String fullPrompt = IterativeExecutor.turnPrompt(
                IterativeExecutor.conversation(nextPrompt, transcript),
                guard.perturbation(), notices.dueNow(), notices.stillRunning());
        boolean delivered = false;
        try {
            String answer = completionService.complete(new PromptData(systemPrompt, fullPrompt),
                                               new HashMap<>());
            delivered = true;
            return answer;
        } finally {
            if (delivered) {
                notices.delivered();
            } else {
                notices.undelivered();
            }
        }
    }

    /** What a command is held to when it states no contract of its own. */
    private static String genericSystemPrompt() {
        return "You are an AI assistant working iteratively to complete a software task. " +
               "You proceed ONE step at a time: respond to the current question, and you will be " +
               "shown the result before the next step. " +
               "Respond concisely and directly in exactly the format the current prompt asks for, " +
               "without extra commentary. " +
               "When the task is fully complete, say so clearly so the loop can finish.";
    }
}
