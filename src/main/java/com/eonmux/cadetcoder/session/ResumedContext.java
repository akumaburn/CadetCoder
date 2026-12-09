package com.eonmux.cadetcoder.session;

import com.eonmux.cadetcoder.ai.PromptBudget;
import com.eonmux.cadetcoder.ai.PromptSize;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.logging.DebugLogger;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Turns a restored session's conversation history into the opening of a new run's transcript.
 *
 * <h2>Why resuming needs this at all</h2>
 *
 * <p>{@code --continue} and {@code --resume} restore a {@link SessionState}. Restoring the session's
 * identity and todo list is not enough on its own: without the conversation itself, a resumed run
 * would begin with a model that had been told nothing about what it was resuming.</p>
 *
 * <h2>Why only the tail, and why marked</h2>
 *
 * <p>A long session's history is larger than the window it has to fit into, so all of it cannot come
 * back. The most recent turns are kept, because a resumed session continues from where it stopped;
 * dropping from the front is the same choice the transcript compactor makes for the same reason.</p>
 *
 * <p>What comes back is labelled as an earlier session rather than being pasted in as though it had
 * just happened. Unmarked, the model reads the last thing it said before the break as the thing it
 * just said, and continues mid-thought from a turn the user may have abandoned hours ago.</p>
 */
public final class ResumedContext {

    /**
     * Share of the prompt budget restored history may occupy.
     *
     * <p>A quarter. The point of resuming is to continue working, so most of the window has to stay
     * available for the work; history that crowds out the current task has defeated itself.</p>
     */
    static final double BUDGET_SHARE = 0.25;

    /** Below this there is no room to restore anything useful. */
    static final int MINIMUM_TOKENS = 256;

    private ResumedContext() {
    }

    /**
     * The restored conversation for this process, or empty when nothing was resumed.
     *
     * <p>Shared so every call that opens a resumed session gets the same context, including the
     * FIRST request of a resumed run — the one that decides what to do with the user's follow-up,
     * and which would otherwise be made with no idea what was being followed up.</p>
     *
     * <p>Restoring is a convenience: a failure to restore is logged, and the run the person asked
     * for starts cold rather than not at all.</p>
     *
     * @param session the run's session
     * @param ai      the AI settings, whose model sets the budget and how text is measured
     * @param budget  how many tokens a prompt may take
     * @return entries to lead a prompt with, empty for a fresh session or one that could not be
     *         restored
     */
    public static List<String> forSession(Supplier<SessionStore> session,
                                          AiConfig ai, PromptBudget budget) {
        try {
            SessionStore sessions = session.get();
            if (!sessions.isResumed()) {
                return List.of();
            }
            return seed(sessions.getConversationHistory(), budget.tokens(ai),
                        PromptSize.configuredModel(ai), budget.size());
        } catch (RuntimeException e) {
            DebugLogger.getInstance().warn("ResumedContext",
                    "The resumed conversation was not restored; the run starts without it", e);
            return List.of();
        }
    }

    /**
     * Builds the transcript entries a resumed run should start from.
     *
     * @param history      the restored conversation, oldest first; may be null or empty
     * @param budgetTokens the prompt budget the run has to fit inside
     * @param model        the model the entries are measured for, as
     *                     {@link PromptSize#configuredModel} names it; {@code null} for none
     * @param size         how many of that model's tokens a text takes
     * @return entries to seed the transcript with, empty when there is nothing worth restoring
     */
    public static List<String> seed(List<String> history, int budgetTokens, String model,
                                    PromptSize size) {
        if (history == null || history.isEmpty()) {
            return List.of();
        }
        int allowance = (int) (Math.max(0, budgetTokens) * BUDGET_SHARE);
        if (allowance < MINIMUM_TOKENS) {
            return List.of();
        }
        List<String> kept = newestWithin(history, allowance, model, size);
        if (kept.isEmpty()) {
            return List.of();
        }
        List<String> seeded = new ArrayList<>(kept.size() + 2);
        seeded.add(opening(history.size() - kept.size(), kept.size()));
        seeded.addAll(kept);
        seeded.add("System: [End of the resumed conversation. What follows is new.]");
        return seeded;
    }

    /**
     * The newest non-blank entries whose estimated size together fits {@code allowance}, walking
     * backwards because the newest turns are the ones a resumed session continues from.
     *
     * @return the entries, oldest first
     */
    private static List<String> newestWithin(List<String> history, int allowance, String model,
                                             PromptSize size) {
        List<String> kept  = new ArrayList<>();
        int          spent = 0;
        for (int i = history.size() - 1; i >= 0; i--) {
            String entry = history.get(i);
            if (entry == null || entry.isBlank()) {
                continue;
            }
            int cost = size.tokens(model, entry);
            if (spent + cost > allowance) {
                break;
            }
            kept.add(0, entry);
            spent += cost;
        }
        return kept;
    }

    /** The line that marks what follows as an earlier session, and says how much of it is shown. */
    private static String opening(int dropped, int shown) {
        String extent = dropped > 0
                ? dropped + " earlier turn" + (dropped == 1 ? "" : "s")
                  + " are not shown; the " + shown + " most recent follow."
                : "The conversation so far follows.";
        return "System: [Resumed session. " + extent
               + " This happened BEFORE the current request, which comes after it.]";
    }
}
