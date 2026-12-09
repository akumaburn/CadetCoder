package com.eonmux.cadetcoder.harness.plan;

import com.eonmux.cadetcoder.harness.model.WorldModel;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The action that settles an argument between models, searched for rather than reasoned about.
 *
 * <h2>Why an agent needs this at all</h2>
 *
 * <p>Two models that both survive a replay of the whole ledger are both consistent with everything
 * that has ever happened, so certifying either again learns nothing. What separates them is an
 * action on which they predict different things -- and until that action is taken, the agent is
 * carrying two theories and acting on whichever it happened to write last. Asking a language model
 * to imagine such an action is asking it to do in prose what a search does exactly: the search
 * cannot overlook a case, and it comes back with the shortest one.</p>
 *
 * <h2>Why the shortest one matters</h2>
 *
 * <p>Every step of an experiment is a real action on the real environment, charged to the budget and
 * possibly not undoable. Breadth first over joint states is therefore not a default but the point:
 * a five-step experiment when a two-step one exists costs three actions to learn the same fact.</p>
 *
 * <h2>Why the search runs over joint states</h2>
 *
 * <p>The candidates disagree about where an action leads, so after the first step they are not in
 * the same place any more and cannot be searched separately. A node is therefore where every
 * candidate thinks the world is, and two nodes are the same only when every candidate says so --
 * which is also what makes the search terminate on candidates that only differ far out.</p>
 */
public final class Discrimination {

    /** How far out an experiment is worth looking before the agent should be told there isn't one. */
    public static final int STANDARD_HORIZON = 6;

    private Discrimination() {
    }

    /**
     * The shortest experiment that tells these candidates apart.
     *
     * @param candidates  the models to distinguish, each of which the ledger has failed to refute
     * @param observation where the world is now
     * @param offered     what the environment allows, or {@code null} when it allows anything
     * @return the experiment, or why there isn't one
     */
    public static DiscriminationResult between(List<WorldModel> candidates, Object observation,
                                               List<Object> offered) {
        return between(candidates, observation, offered,
                       SearchLimits.standard().toDepth(STANDARD_HORIZON));
    }

    /**
     * {@link #between(List, Object, List)} under budgets of the caller's choosing.
     *
     * @param limits what stops the search, including how far out an experiment may be
     */
    public static DiscriminationResult between(List<WorldModel> candidates, Object observation,
                                               List<Object> offered, SearchLimits limits) {
        String refusal = refused(candidates);
        if (refusal != null) {
            return DiscriminationResult.broken(refusal, SearchEffort.nothing());
        }
        return new JointSearch(fresh(candidates), offered, limits).from(observation);
    }

    /**
     * Why these candidates cannot be told apart by any search.
     *
     * <p>The same model twice is the case worth naming. A search would report it as observationally
     * equivalent, which is true, useless, and indistinguishable from the finding that two genuinely
     * different theories happen to coincide.</p>
     */
    private static String refused(List<WorldModel> candidates) {
        if (candidates == null || candidates.size() < 2) {
            return "an experiment needs at least two candidate models to tell apart";
        }
        Set<String> digests = new LinkedHashSet<>();
        for (WorldModel candidate : candidates) {
            if (candidate == null) {
                return "one of the candidates is missing, so there is nothing to predict with";
            }
            digests.add(candidate.digest());
        }
        if (digests.size() < 2) {
            return "these candidates are all the same model, so no action can tell them apart";
        }
        return null;
    }

    /**
     * The candidates as models nothing has been asked of yet.
     *
     * <p>Coverage is what a certificate measures against the ledger, and a search touches every rule
     * a model has within a few hundred states. Searching with the agent's own models would spend
     * that measurement on an experiment that has not happened.</p>
     */
    private static List<WorldModel> fresh(List<WorldModel> candidates) {
        List<WorldModel> models = new ArrayList<>();
        for (WorldModel candidate : candidates) {
            models.add(candidate.fresh());
        }
        return models;
    }
}
