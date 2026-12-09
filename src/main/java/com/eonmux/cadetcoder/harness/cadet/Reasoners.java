package com.eonmux.cadetcoder.harness.cadet;

import com.eonmux.cadetcoder.ai.AIClient;
import com.eonmux.cadetcoder.ai.CompletionService;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.harness.loop.Reasoner;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.util.List;
import java.util.function.Consumer;

/**
 * Who a run thinks with, weakest first.
 *
 * <h2>Why the tool does not choose the stronger model</h2>
 *
 * <p>A run that stops getting anywhere hands the transcript to the next reasoner in this list. Which
 * of two models is the stronger one is a fact about the account paying for them -- their prices, the
 * rate limits on them, and what the person actually wants spent on a task that has already stalled
 * -- so it is named in {@code ai.escalateTo} and never guessed. A tool that picked one would be
 * spending somebody's money on a judgement it has no way to make.</p>
 *
 * <h2>Why a hand-over that cannot happen is said out loud</h2>
 *
 * <p>A run with one reasoner and a run with two look identical from the outside until the plateau
 * arrives, and by then the escalation that was configured has silently not happened. Every way of
 * naming a model this tool cannot hand to -- no provider to run it on, a provider it does not know,
 * or the model already in use -- is reported when the run starts, while there is still something the
 * user can do about it.</p>
 */
public final class Reasoners {

    private Reasoners() {
    }

    /**
     * The reasoners this tool's configuration calls for.
     *
     * @param ai     the AI configuration, which names what the run escalates to; {@code null} when
     *               there is none
     * @param models what answers the reasoners' questions, and reaches the stronger model with the
     *               same account
     * @return whichever model this tool is connected to, then whatever {@code ai.escalateTo} names
     */
    public static List<Reasoner> configured(AiConfig ai, CompletionService models) {
        return from(ai, models, OutputFormatter::printWarning);
    }

    /**
     * The same list, telling a caller of its own why a hand-over is not in it.
     *
     * @param ai     the AI configuration, or {@code null} when there is none
     * @param models what answers the reasoners' questions
     * @param report told why a configured hand-over is not in the list
     * @return the reasoners, weakest first, never empty
     */
    static List<Reasoner> from(AiConfig ai, CompletionService models,
                               Consumer<String> report) {
        Reasoner active   = ModelReasoner.active(models);
        String   stronger = escalationTarget(ai, report);
        if (stronger == null) {
            return List.of(active);
        }
        AIClient client = models.clientFor(stronger);
        if (client == null) {
            report.accept("ai.escalateTo names " + stronger + ", but ai.provider is "
                          + (ai.getProvider() == null || ai.getProvider().isBlank()
                             ? "not set" : "'" + ai.getProvider() + "', which is not a provider this"
                                           + " tool knows")
                          + ", so there is nowhere to ask it. This run cannot escalate.");
            return List.of(active);
        }
        return List.of(active, new ModelReasoner(client.getModelName(), models, client));
    }

    /**
     * The model {@code ai.escalateTo} names, when it is one a stalled run can be handed to.
     *
     * @return the model, or {@code null} when none is named or it is the model already in use,
     *         which is told to {@code report}
     */
    private static String escalationTarget(AiConfig ai, Consumer<String> report) {
        String stronger = ai == null || ai.getEscalateTo() == null ? "" : ai.getEscalateTo().trim();
        if (stronger.isEmpty()) {
            return null;
        }
        if (stronger.equals(ai.getModel())) {
            report.accept("ai.escalateTo names " + stronger + ", which is the model already in use."
                          + " Handing a stalled run back to the model that stalled is not an"
                          + " escalation, so this run has one reasoner.");
            return null;
        }
        return stronger;
    }
}
