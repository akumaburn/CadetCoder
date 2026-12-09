package com.eonmux.cadetcoder.harness.plan;

import com.eonmux.cadetcoder.harness.model.ModelException;
import com.eonmux.cadetcoder.harness.model.WorldModel;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Optional;

/**
 * The shortest plan there is, found by looking at everything one step further out.
 *
 * <p>Breadth first is the default because the shortest plan is the one with the fewest chances to be
 * wrong. A model that can offer a heuristic gets a better search; a model that cannot gets this one
 * rather than a depth-first walk that would return a hundred-step answer to a three-step problem.</p>
 *
 * <p>One search runs once; not thread-safe.</p>
 */
final class BreadthFirst {

    private record Reached(Object state, String key, int depth) {
    }

    private final SearchProblem  problem;
    private final WorldModel     model;
    private final SearchLimits   limits;
    private final Clock          clock;
    private final Trail          trail = new Trail();
    private final Deque<Reached> queue = new ArrayDeque<>();

    private int expanded;
    private int deepest;

    /**
     * @param problem what to search, on the model the search may spend, with its goal settled
     * @param limits  what stops the search
     */
    BreadthFirst(SearchProblem problem, SearchLimits limits) {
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
        queue.addLast(new Reached(start, startKey, 0));
        while (!queue.isEmpty()) {
            SearchStatus stopped = clock.stopped(expanded);
            if (stopped != null) {
                return SearchResult.stopped(stopped, effort(deepest));
            }
            Optional<SearchResult> arrived = expand(queue.removeFirst());
            if (arrived.isPresent()) {
                return arrived.get();
            }
        }
        return SearchResult.stopped(SearchStatus.EXHAUSTED, effort(deepest));
    }

    /**
     * Takes one state apart, queueing every state it leads to that the search has not reached.
     *
     * @return the plan, when one step from this state arrives
     */
    private Optional<SearchResult> expand(Reached reached) {
        if (reached.depth() >= limits.maxDepth()) {
            return Optional.empty();
        }
        expanded++;
        int depth = reached.depth() + 1;
        for (Object action : model.actions(reached.state(), problem.offered())) {
            Object next    = model.step(reached.state(), action);
            String nextKey = model.key(next);
            if (problem.goal().test(next)) {
                String at = trail.reach(nextKey, reached.key(), action);
                return Optional.of(SearchResult.found(trail.plan(at), effort(depth)));
            }
            if (!trail.knows(nextKey)) {
                trail.link(nextKey, reached.key(), action);
                deepest = Math.max(deepest, depth);
                queue.addLast(new Reached(next, nextKey, depth));
            }
        }
        return Optional.empty();
    }

    private SearchEffort effort(int depthReached) {
        return clock.effort(expanded, trail.size(), depthReached);
    }
}
