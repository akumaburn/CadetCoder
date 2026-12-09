package com.eonmux.cadetcoder.harness.plan;

import com.eonmux.cadetcoder.harness.Json;
import com.eonmux.cadetcoder.harness.model.GroundingException;
import com.eonmux.cadetcoder.harness.model.ModelException;
import com.eonmux.cadetcoder.harness.model.WorldModel;
import com.eonmux.cadetcoder.harness.spec.Prediction;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Breadth first over joint states: where every candidate thinks the world is, one action further
 * out each round, until the candidates predict different things. {@link Discrimination} says why
 * the search runs over joint states.
 *
 * <p>One search runs once; not thread-safe.</p>
 */
final class JointSearch {

    /** Where every candidate thinks the world is, and how the agent got them there. */
    private record Reached(List<Object> states, List<Object> path) {
    }

    private final List<WorldModel> models;
    private final List<Object>     offered;
    private final SearchLimits     limits;
    private final Clock            clock;
    private final Set<String>      seen  = new LinkedHashSet<>();
    private final Deque<Reached>   queue = new ArrayDeque<>();

    private int expanded;
    private int deepest;

    /**
     * @param models  the candidates, as models the search may spend
     * @param offered what the environment allows, or {@code null} when it allows anything
     * @param limits  what stops the search, including how far out an experiment may be
     */
    JointSearch(List<WorldModel> models, List<Object> offered, SearchLimits limits) {
        this.models  = models;
        this.offered = offered;
        this.limits  = limits;
        this.clock   = new Clock(limits);
    }

    /**
     * Searches from one observation; a model that fails on the way breaks the search rather than
     * escaping it.
     *
     * @param observation where the world is now
     * @return the experiment, or why there isn't one
     */
    DiscriminationResult from(Object observation) {
        try {
            return explore(observation);
        } catch (ModelException failure) {
            return DiscriminationResult.broken(failure.getMessage(), effort(deepest));
        }
    }

    private DiscriminationResult explore(Object observation) {
        List<Object> start = grounded(observation);
        seen.add(jointKey(start));
        queue.addLast(new Reached(start, List.of()));
        while (!queue.isEmpty()) {
            SearchStatus stopped = clock.stopped(expanded);
            if (stopped != null) {
                return DiscriminationResult.stopped(stopped, effort(deepest));
            }
            Optional<DiscriminationResult> parted = expand(queue.removeFirst());
            if (parted.isPresent()) {
                return parted.get();
            }
        }
        return DiscriminationResult.stopped(SearchStatus.EXHAUSTED, effort(deepest));
    }

    /**
     * Tries every action from one joint state, queueing every joint state not seen before.
     *
     * @return the experiment, when one action from this state makes the candidates disagree
     */
    private Optional<DiscriminationResult> expand(Reached reached) {
        int depth = reached.path().size();
        if (depth >= limits.maxDepth()) {
            return Optional.empty();
        }
        expanded++;
        for (Object action : models.get(0).actions(reached.states().get(0), offered)) {
            List<Object> next        = stepped(reached.states(), action);
            List<Object> predictions = predicted(next);
            if (!Agreement.holds(predictions)) {
                return Optional.of(DiscriminationResult.found(
                        extended(reached.path(), action),
                        parting(depth, action, predictions),
                        effort(depth + 1)));
            }
            if (seen.add(jointKey(next))) {
                deepest = Math.max(deepest, depth + 1);
                queue.addLast(new Reached(next, extended(reached.path(), action)));
            }
        }
        return Optional.empty();
    }

    private List<Object> grounded(Object observation) {
        List<Object> states = new ArrayList<>();
        for (WorldModel model : models) {
            try {
                states.add(model.parse(observation));
            } catch (GroundingException failure) {
                throw new ModelException("candidate " + model.digest()
                                         + " cannot read the observation the experiment would start "
                                         + "from: " + failure.getMessage(), failure);
            }
        }
        return states;
    }

    private List<Object> stepped(List<Object> states, Object action) {
        List<Object> next = new ArrayList<>();
        for (int at = 0; at < models.size(); at++) {
            next.add(models.get(at).step(states.get(at), action));
        }
        return next;
    }

    private List<Object> predicted(List<Object> states) {
        List<Object> predictions = new ArrayList<>();
        for (int at = 0; at < models.size(); at++) {
            predictions.add(models.get(at).predict(states.get(at)));
        }
        return predictions;
    }

    private Disagreement parting(int step, Object action, List<Object> predictions) {
        Map<String, String>       said  = new LinkedHashMap<>();
        Map<String, List<String>> camps = new LinkedHashMap<>();
        for (int at = 0; at < models.size(); at++) {
            String digest     = models.get(at).digest();
            Object prediction = predictions.get(at);
            said.put(digest, Prediction.describe(prediction));
            camps.computeIfAbsent(Agreement.camp(prediction), camp -> new ArrayList<>()).add(digest);
        }
        return new Disagreement(step, action, said, new ArrayList<>(camps.values()));
    }

    private String jointKey(List<Object> states) {
        List<Object> keys = new ArrayList<>();
        for (int at = 0; at < models.size(); at++) {
            keys.add(models.get(at).key(states.get(at)));
        }
        return Json.canonical(keys);
    }

    private SearchEffort effort(int depthReached) {
        return clock.effort(expanded, seen.size(), depthReached);
    }

    private static List<Object> extended(List<Object> path, Object action) {
        List<Object> longer = new ArrayList<>(path);
        longer.add(action);
        return List.copyOf(longer);
    }
}
