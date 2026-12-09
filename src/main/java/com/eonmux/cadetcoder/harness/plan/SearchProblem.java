package com.eonmux.cadetcoder.harness.plan;

import com.eonmux.cadetcoder.harness.model.WorldModel;

import java.util.List;
import java.util.function.Predicate;

/**
 * What a search is asked: the theory to search inside, where the world is, what the environment
 * allows, and what counts as arriving.
 *
 * @param model   the theory to plan inside
 * @param start   where the world is
 * @param offered what the environment allows, or {@code null} when it allows anything
 * @param goal    what counts as arriving, or {@code null} to use the model's {@code is_goal}
 */
public record SearchProblem(WorldModel model, Object start, List<Object> offered,
                            Predicate<Object> goal) {

    /**
     * The same problem on a model nothing has been asked of yet, with the arrival test settled.
     *
     * <p>A search touches every rule in a model within a few hundred states, so it runs on a fresh
     * model to leave the caller's coverage as it found it. A goal left to the model is asked of that
     * fresh model too.</p>
     */
    SearchProblem onFreshModel() {
        WorldModel planning = model.fresh();
        return new SearchProblem(planning, start, offered, goal == null ? planning::isGoal : goal);
    }
}
