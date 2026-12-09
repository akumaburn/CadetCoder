package com.eonmux.cadetcoder.harness.cadet;

import com.eonmux.cadetcoder.ai.ModelAccess;
import com.eonmux.cadetcoder.ai.UberMode;
import com.eonmux.cadetcoder.commands.QueuedMessages;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.harness.loop.RunSignals;
import com.eonmux.cadetcoder.harness.loop.SystemPrompt;
import com.eonmux.cadetcoder.jobs.BackgroundNotices;
import com.eonmux.cadetcoder.prompts.PromptTemplateEngine;

import java.util.List;

/**
 * What this tool has to say to a run while it is going: check-ins that have come due, and a question
 * about a completion it has just claimed.
 *
 * <h2>Why this is here and not in the harness</h2>
 *
 * <p>Both are about how this tool is used rather than about how a run works. Timers are set by a
 * command the agent ran, through this tool's registry; whether a claim of completion is worth
 * questioning is a setting the person at the terminal chose. The harness is the part that knows
 * about ledgers and evidence and nothing about either of those, so it asks and this answers.</p>
 *
 * <h2>Why one of these belongs to one run</h2>
 *
 * <p>The count of claims questioned is per run. Shared between runs, a long first run would spend
 * the budget and every run after it would have its first claim believed -- so one is built for each
 * run and discarded with it.</p>
 */
public final class CadetSignals implements RunSignals {

    /** How the agent is told to go on, and how to end, when a claim of completion is sent back. */
    private static final String HOW_TO_FINISH =
            "If anything remains, carry on as usual. If everything really is done and verified, "
            + "reply " + SystemPrompt.DONE + " again and the run will end.";

    /** What this run was asked for, which is the thing a claim of completion is checked against. */
    private final String task;

    /** Where the messages the person sends while the run goes on come from. */
    private final QueuedMessages.Conversation conversation;

    /** The AI settings, which say whether runs are driven to the end. */
    private final AiConfig ai;

    /** The prompt templates, among them the standing instruction a driven run is given. */
    private final PromptTemplateEngine   prompts;

    /** The timers that came due and the jobs that ended, said between rounds. */
    private final BackgroundNotices      notices;

    private int questionsAsked;

    /**
     * @param task    what the run was asked to do
     * @param model   the AI settings, which say whether runs are driven to the end, and the prompt
     *                templates the standing instruction is written from
     * @param notices the timers that came due and the jobs that ended, said between rounds
     */
    public CadetSignals(String task, ModelAccess model, BackgroundNotices notices) {
        this(task, QueuedMessages.Conversation.NONE, model, notices);
    }

    /**
     * @param task         what this run was asked for
     * @param conversation where the messages the person sends while the run goes on come from
     * @param model        the AI settings, which say whether runs are driven to the end, and the
     *                     prompt templates the standing instruction is written from
     * @param notices      the timers that came due and the jobs that ended, said between rounds
     */
    public CadetSignals(String task, QueuedMessages.Conversation conversation, ModelAccess model,
                        BackgroundNotices notices) {
        this.task         = task;
        this.conversation = conversation;
        this.ai           = model.ai();
        this.prompts      = model.prompts();
        this.notices      = notices;
    }

    @Override
    public String standingInstruction() {
        return UberMode.directive(ai, prompts);
    }

    @Override
    public String beforeRound() {
        String notice = notices.dueNow();
        // The harness writes whatever this returns straight into the transcript, and the transcript
        // is what every later prompt is built from -- so by the time this returns the reminder has
        // arrived somewhere the model will read it, with nothing in between that can lose it.
        notices.delivered();
        return notice;
    }

    @Override
    public List<String> fromThePerson() {
        return conversation.take();
    }

    @Override
    public void agentReplied() {
        conversation.delivered();
    }

    @Override
    public String questionDone(String declaration) {
        if (!UberMode.shouldQuestion(questionsAsked, ai)) {
            return "";
        }
        questionsAsked++;
        return UberMode.challenge(questionsAsked, UberMode.Claim.unplanned(task, declaration),
                                  HOW_TO_FINISH);
    }

    /** @return how many of this run's claims of completion have been questioned */
    public int questionsAsked() {
        return questionsAsked;
    }
}
