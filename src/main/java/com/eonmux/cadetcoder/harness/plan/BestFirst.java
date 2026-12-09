package com.eonmux.cadetcoder.harness.plan;

import com.eonmux.cadetcoder.harness.model.ModelException;
import com.eonmux.cadetcoder.harness.model.WorldModel;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Queue;

/**
 * The same search, in the order the model's own estimate suggests.
 *
 * <p>A heuristic is optional and unverified: nothing checks that a model's estimate never
 * overestimates, so this is not guaranteed to return the shortest plan. That is an acceptable trade
 * for a search that finishes on a problem breadth first cannot reach the end of, and it is why a
 * model without a heuristic gets breadth first rather than something invented on its behalf.</p>
 *
 * <p>The goal is checked as each state is produced, before the search decides it has been somewhere
 * already, for the same reason it is in breadth first: a {@code key} that leaves out a goal-relevant
 * field must not be able to throw the answer away.</p>
 *
 * <p>One search runs once; not thread-safe.</p>
 */
final class BestFirst {

    private record Reached(double estimate, long order, int cost, Object state, String key) {
    }

    /** Ties are broken by arrival, so the same model and start always produce the same plan. */
    private static final Comparator<Reached> NEAREST =
            Comparator.comparingDouble(Reached::estimate).thenComparingLong(Reached::order);

    private final SearchProblem        problem;
    private final WorldModel           model;
    private final SearchLimits         limits;
    private final Clock                clock;
    private final Trail                trail    = new Trail();
    private final Map<String, Integer> cheapest = new HashMap<>();
    private final Queue<Reached>       frontier = new PriorityQueue<>(NEAREST);

    private int  expanded;
    private int  deepest;
    private long arrival;

    /**
     * @param problem what to search, on the model the search may spend, with its goal settled
     * @param limits  what stops the search
     */
    BestFirst(SearchProblem problem, SearchLimits limits) {
        this.problem = problem;
        this.model   = problem.model();
        this.limits  = limits;
        this.clock   = new Clock(limits);
    }

    /** Runs the search; a model that fails on the way breaks it rather than escaping it. */
    SearchResult search() {
        try {
            return explore();
        } catch (ModelException failure) {
            return SearchResult.broken(failure.getMessage(), effort(deepest));
        }
    }

    private SearchResult explore() {
        Object start = problem.start();
        if (problem.goal().test(start)) {
            return SearchResult.found(List.of(), clock.effort(0, 1, 0));
        }
        String startKey = model.key(start);
        trail.start(startKey);
        cheapest.put(startKey, 0);
        frontier.add(new Reached(estimate(start), arrival++, 0, start, startKey));
        while (!frontier.isEmpty()) {
            SearchStatus stopped = clock.stopped(expanded);
            if (stopped != null) {
                return SearchResult.stopped(stopped, effort(deepest));
            }
            Optional<SearchResult> arrived = expand(frontier.poll());
            if (arrived.isPresent()) {
                return arrived.get();
            }
        }
        return SearchResult.stopped(SearchStatus.EXHAUSTED, effort(deepest));
    }

    /**
     * Takes one state apart, queueing every state it reaches more cheaply than before.
     *
     * @return the plan, when one step from this state arrives
     */
    private Optional<SearchResult> expand(Reached reached) {
        if (reached.cost() > cheapest.getOrDefault(reached.key(), reached.cost())
            || reached.cost() >= limits.maxDepth()) {
            return Optional.empty();
        }
        expanded++;
        int cost = reached.cost() + 1;
        for (Object action : model.actions(reached.state(), problem.offered())) {
            Object next    = model.step(reached.state(), action);
            String nextKey = model.key(next);
            if (problem.goal().test(next)) {
                String at = trail.reach(nextKey, reached.key(), action);
                return Optional.of(SearchResult.found(trail.plan(at), effort(cost)));
            }
            if (cost < cheapest.getOrDefault(nextKey, Integer.MAX_VALUE)) {
                cheapest.put(nextKey, cost);
                trail.link(nextKey, reached.key(), action);
                deepest = Math.max(deepest, cost);
                frontier.add(new Reached(cost + estimate(next), arrival++, cost, next, nextKey));
            }
        }
        return Optional.empty();
    }

    private double estimate(Object state) {
        Double guess = model.heuristic(state);
        return guess == null ? 0.0 : guess;
    }

    private SearchEffort effort(int depthReached) {
        return clock.effort(expanded, trail.size(), depthReached);
    }
}
