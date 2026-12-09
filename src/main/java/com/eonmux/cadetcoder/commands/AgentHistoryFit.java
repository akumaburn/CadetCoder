package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.ModelAccess;
import com.eonmux.cadetcoder.ai.PromptBudget;
import com.eonmux.cadetcoder.ai.PromptSize;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.config.CompactionConfig;

import java.util.List;

/**
 * Keeps the classic agent's prompt inside the model's context window.
 *
 * <h2>What is given up</h2>
 *
 * <p>The prompt carries every action the run took, each with its output. The outputs are nearly all
 * of its size, and they are what can be given up: the action itself stays, with its exit code, so
 * the model still knows what it did and in what order, and the loop guard still knows what it ran.
 * The oldest go first. The latest stays, because the model decides its next step from it.</p>
 *
 * <h2>When</h2>
 *
 * <p>On the rule the chat loop's {@link TranscriptCompactor} follows: once the prompt passes the
 * trigger share of the budget, outputs are left out until it is back under the target share, so a
 * run gives up its outputs once every several steps rather than on every step. After a refusal for
 * length the same is done whatever the estimate says, because the provider's count is the one that
 * decides.</p>
 *
 * <p>Thread-safe: it holds only the settings; the run it fits is changed only through its own
 * methods.</p>
 */
final class AgentHistoryFit {

    /** The AI settings, which name the model whose window and tokens the prompt is measured in. */
    private final AiConfig         ai;
    /** How many tokens the prompt may take, which the compaction shares are shares of. */
    private final PromptBudget                   budget;
    /** The compaction settings: whether to leave outputs out, when, and down to what. */
    private final CompactionConfig compaction;

    /**
     * @param model      the model the prompt is measured for, and the budget it is held to
     * @param compaction the compaction settings, read on every turn
     */
    AgentHistoryFit(ModelAccess model, CompactionConfig compaction) {
        this.ai         = model.ai();
        this.budget     = model.budget();
        this.compaction = compaction;
    }

    /**
     * Leaves the oldest outputs out of the prompt once it has grown past the trigger.
     *
     * @param state        the run, which records how many outputs are left out
     * @param systemPrompt the system prompt as sent, which counts against the same budget
     * @param userPrompt   the user prompt as built
     * @return what was left out, or {@code null} when nothing was; the prompt then has to be built
     *         again
     */
    String fit(AgentState state, String systemPrompt, String userPrompt) {
        CompactionConfig settings = enabledSettings();
        if (settings == null) {
            return null;
        }
        int allowed = budget.tokens(ai);
        int prompt  = budget.size().tokens(ai, systemPrompt) + budget.size().tokens(ai, userPrompt);
        if (prompt < settings.getTrigger() * allowed) {
            return null;
        }
        return leaveOut(state, prompt, allowed, prompt - (int) (settings.getTarget() * allowed));
    }

    /**
     * Leaves the oldest outputs out of a prompt the provider refused as too long, whatever the
     * estimate says.
     *
     * <p>The refused prompt is larger than the model's window, so half of it is near half the
     * window, where compaction aims. Without a count, the estimate says nothing.</p>
     *
     * @param state        the run, which records how many outputs are left out
     * @param systemPrompt the system prompt as sent, which counts against the same budget
     * @param userPrompt   the user prompt as built
     * @return what was left out, or {@code null} when nothing was
     */
    String fitAfterRefusal(AgentState state, String systemPrompt, String userPrompt) {
        CompactionConfig settings = enabledSettings();
        if (settings == null) {
            return null;
        }
        int allowed = budget.tokens(ai);
        int prompt  = budget.size().tokens(ai, systemPrompt) + budget.size().tokens(ai, userPrompt);
        int excess  = prompt - (int) (settings.getTarget() * allowed);
        return leaveOut(state, prompt, allowed, Math.max(excess, prompt / 2));
    }

    /** @return the compaction settings when compaction is on, otherwise {@code null} */
    private CompactionConfig enabledSettings() {
        return compaction.isEnabled() ? compaction : null;
    }

    /**
     * Leaves out the oldest outputs, never the latest, until {@code excess} tokens are reclaimed.
     *
     * @return what was left out, or {@code null} when nothing could be
     */
    private String leaveOut(AgentState state, int prompt, int allowed, int excess) {
        List<AgentState.ActionResult> actions = state.getExecutedActions();
        String model     = PromptSize.configuredModel(ai);
        int    first     = state.outputsLeftOut();
        int    next      = first;
        int    reclaimed = 0;
        while (next < actions.size() - 1 && reclaimed < excess) {
            reclaimed += budget.size().tokens(model, AgentPrompts.outputShown(actions.get(next)));
            next++;
        }
        if (next == first) {
            new PromptOverLimitNotice(budget).warnIfOver(prompt, allowed, ai);
            return null;
        }
        state.leaveOutOutputsBefore(next);

        int given = next - first;
        String note = given + " earlier output" + (given == 1 ? "" : "s") + " left out, ~"
                      + reclaimed + " tokens reclaimed";
        return prompt - reclaimed <= allowed
               ? note
               : note + "; still " + PromptOverLimitNotice.measured(prompt - reclaimed, allowed);
    }
}
