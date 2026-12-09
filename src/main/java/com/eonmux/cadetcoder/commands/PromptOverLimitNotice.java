package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.ContextWindow;
import com.eonmux.cadetcoder.ai.PromptBudget;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.util.Objects;

/**
 * What the person watching is told when a prompt is still too big to send after compaction.
 *
 * <p>Being over the compaction TRIGGER is ordinary and says nothing worth printing; being over the
 * BUDGET is the request that cannot be sent -- a refusal the retry policy will not repeat, which
 * ends the run and loses the task -- and the person watching is the only one who can do anything
 * about it.</p>
 *
 * <p>The window is named as well as the excess, because the two failures this covers look
 * identical without it: a transcript that has genuinely grown too long, and a window that was
 * assumed because the model is served through a gateway the catalog does not list.</p>
 *
 * <p>Thread-safe: its state is fixed at construction.</p>
 */
final class PromptOverLimitNotice {

    /** The budget the prompt is held to, and the window and reply reserve it is taken out of. */
    private final PromptBudget limits;

    /** @param limits the budget the prompt is held to, and the window it is taken out of */
    PromptOverLimitNotice(PromptBudget limits) {
        this.limits = Objects.requireNonNull(limits, "limits");
    }

    /**
     * Says plainly when the prompt is still too big to send, and nothing otherwise.
     *
     * @param promptTokens the whole prompt as it stands
     * @param budget       what it has to fit inside
     * @param ai           the AI settings, which name the model whose window it is
     */
    void warnIfOver(int promptTokens, int budget, AiConfig ai) {
        if (promptTokens > budget) {
            ContextWindow.Window window = limits.window().current(ai);
            OutputFormatter.printWarning(
                    "Cannot make this request fit: " + measured(promptTokens, budget) + ". "
                    + whereTheLimitComesFrom(window, ai));
            OutputFormatter.printInfo(whatToDoAboutIt(window));
        }
    }

    /**
     * The limit's provenance, in one sentence.
     *
     * @param window the input window and where its figure came from
     * @param ai     the AI settings, which name the model whose reply is reserved for
     * @return the sentence to print under the measurement
     */
    String whereTheLimitComesFrom(ContextWindow.Window window, AiConfig ai) {
        int reserve = limits.replyReserveTokens(window.tokens(), ai);
        return "The limit is the " + count(window.tokens()) + "-token input window ("
               + window.source() + ") less " + count(reserve) + " held back for the reply and "
               + count(PromptBudget.SAFETY_MARGIN_TOKENS) + " for measurement error.";
    }

    /**
     * What the person reading can do, named in the order they should try it.
     *
     * <p>A window that was assumed is a setting away from being right, and saying so is the whole
     * point of naming the source. A window that is already the model's own leaves only the
     * transcript, so that is what is offered instead.</p>
     *
     * @param window the input window and where its figure came from
     * @return the line to print
     */
    static String whatToDoAboutIt(ContextWindow.Window window) {
        if (window.source().startsWith("assumed")) {
            return "Run '" + CommandUsage.prefix() + "models context <tokens>' with the window "
                   + "this model really has, or start a new session to begin from an empty "
                   + "transcript.";
        }
        return "Start a new session to begin from an empty transcript, or run '"
               + CommandUsage.prefix() + "models context <tokens>' if this model takes more than "
               + "the figure above.";
    }

    /**
     * The prompt and the limit it has to fit inside, as one phrase.
     *
     * <p>Both numbers are printed because an excess alone is true of a run that has gone on too long
     * and of a window the tool merely assumed: 4,068 over a limit of 900,000 is a long session, and
     * 4,068 over a limit of 3,584 is a limit that is wrong. The pair says which at a glance.</p>
     *
     * @param promptTokens the whole prompt as it stands
     * @param budget       what it has to fit inside
     * @return e.g. {@code "about 7,652 tokens of prompt against a limit of 3,584"}
     */
    static String measured(int promptTokens, int budget) {
        return "about " + count(promptTokens) + " tokens of prompt against a limit of "
               + count(budget);
    }

    /** A token count with thousands separated, because these numbers are read, not calculated. */
    private static String count(int tokens) {
        return String.format("%,d", tokens);
    }
}
