package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.parsing.AIAction;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A {@link ChatContext} as the map the executor carries from one step to the next, and back.
 *
 * <h2>Why every read is type-checked</h2>
 *
 * <p>The map is a plain {@code Map<String, Object>} crossing a step boundary, so nothing in the
 * type system says the value under {@code "step"} is still a {@code String}. An unchecked cast
 * would fail deep inside a later step, in a message naming a field this class never mentions. A
 * value of the wrong type is dropped and reported by name here instead.</p>
 *
 * <h2>Why the collections are copied element by element</h2>
 *
 * <p>{@code instanceof List} says nothing about what is in the list: generics are erased, so a
 * cast to {@code List<String>} succeeds over a list of anything at all and only fails later, at
 * whichever unrelated line first reads an element, so guarding that cast with
 * {@code catch (ClassCastException)} would catch nothing. Copying out only the elements of the
 * expected type moves the failure here, where it can be named.</p>
 *
 * <p>The map is passed between steps in memory only and is never serialized, so it may hold live
 * objects: the loop guard and the executor's transcript.</p>
 *
 * <p>Thread-safe: it holds no state; the maps and contexts it reads and builds belong to the
 * caller.</p>
 */
final class ChatContextMap {

    private ChatContextMap() {
    }

    /**
     * The map a step leaves behind.
     *
     * @param context the context as the step left it
     * @return a new map holding every value the context has
     */
    static Map<String, Object> of(ChatContext context) {
        Map<String, Object> map = new HashMap<>();
        putIfPresent(map, "step", context.getStep());
        putIfPresent(map, "userRequest", context.getUserRequest());
        map.put("formatRetryCount", context.getFormatRetryCount());
        putIfPresent(map, "currentAction", context.getCurrentAction());
        putIfPresent(map, "failedAction", context.getFailedAction());
        putIfPresent(map, "lastCommandOutput", context.getLastCommandOutput());
        putIfPresent(map, "lastCommandError", context.getLastCommandError());
        putIfPresent(map, "lastErrorType", context.getLastErrorType());
        putIfPresent(map, "lastErrorDetails", context.getLastErrorDetails());
        map.put("actionRetryCount", context.getActionRetryCount());
        map.put("refusedActionCount", context.getRefusedActionCount());
        map.put("uberChecksPassed", context.getUberChecksPassed());
        putIfPresent(map, "plan", context.getPlan());
        map.put(JobsLeftRunning.ASKED_KEY, context.getJobsAskedAbout());
        map.put("actionHistory", context.getActionHistory());
        map.put("loopGuard", context.getLoopGuard());
        context.getTranscript().ifPresent(transcript -> map.put(RunTranscript.KEY, transcript));
        map.put("foundFiles", context.getFoundFiles());
        return map;
    }

    /**
     * The context a step was left in.
     *
     * @param map what the previous step left behind, or {@code null} before any step has run
     * @param log where a value of the wrong type is reported
     * @return the rebuilt context; never null
     */
    static ChatContext read(Map<String, Object> map, LoggingCommandSupport log) {
        ChatContext context = new ChatContext();
        if (map == null) {
            return context;
        }
        readText(map, log, context);
        readCounts(map, log, context);
        readCollections(map, log, context);
        context.setCurrentAction(action(map, "currentAction", log, context.getCurrentAction()));
        context.setFailedAction(action(map, "failedAction", log, context.getFailedAction()));
        RunTranscript.in(map).ifPresent(context::adoptTranscript);
        // A fresh context is built here on every step, so a guard that were only a field would be
        // reset before it had observed anything.
        if (map.get("loopGuard") instanceof ActionLoopGuard guard) {
            context.setLoopGuard(guard);
        }
        return context;
    }

    private static void readText(Map<String, Object> map, LoggingCommandSupport log,
                                 ChatContext context) {
        context.setStep(text(map, "step", log, context.getStep()));
        context.setUserRequest(text(map, "userRequest", log, context.getUserRequest()));
        context.setLastCommandOutput(
                text(map, "lastCommandOutput", log, context.getLastCommandOutput()));
        context.setLastCommandError(
                text(map, "lastCommandError", log, context.getLastCommandError()));
        context.setLastErrorType(text(map, "lastErrorType", log, context.getLastErrorType()));
        context.setLastErrorDetails(
                text(map, "lastErrorDetails", log, context.getLastErrorDetails()));
        context.setPlan(text(map, "plan", log, context.getPlan()));
    }

    private static void readCounts(Map<String, Object> map, LoggingCommandSupport log,
                                   ChatContext context) {
        context.setFormatRetryCount(
                count(map, "formatRetryCount", log, context.getFormatRetryCount()));
        context.setActionRetryCount(
                count(map, "actionRetryCount", log, context.getActionRetryCount()));
        context.setRefusedActionCount(
                count(map, "refusedActionCount", log, context.getRefusedActionCount()));
        context.setUberChecksPassed(
                count(map, "uberChecksPassed", log, context.getUberChecksPassed()));
    }

    private static void readCollections(Map<String, Object> map, LoggingCommandSupport log,
                                        ChatContext context) {
        strings(map, "actionHistory", log).ifPresent(context::setActionHistory);
        strings(map, JobsLeftRunning.ASKED_KEY, log).ifPresent(context::setJobsAskedAbout);
        pairs(map, "foundFiles", log).ifPresent(context::setFoundFiles);
    }

    private static void putIfPresent(Map<String, Object> map, String key, Object value) {
        if (value != null) {
            map.put(key, value);
        }
    }

    /** The value under {@code key} when it is text, otherwise {@code fallback} and a warning. */
    private static String text(Map<String, Object> map, String key, LoggingCommandSupport log,
                               String fallback) {
        Object value = map.get(key);
        if (value instanceof String text) {
            return text;
        }
        wrongType(value, key, log);
        return fallback;
    }

    /** The value under {@code key} when it is a whole number, otherwise {@code fallback}. */
    private static int count(Map<String, Object> map, String key, LoggingCommandSupport log,
                             int fallback) {
        Object value = map.get(key);
        if (value instanceof Integer number) {
            return number;
        }
        wrongType(value, key, log);
        return fallback;
    }

    /** The value under {@code key} when it is an action, otherwise {@code fallback}. */
    private static AIAction action(Map<String, Object> map, String key,
                                               LoggingCommandSupport log,
                                               AIAction fallback) {
        Object value = map.get(key);
        if (value instanceof AIAction action) {
            return action;
        }
        wrongType(value, key, log);
        return fallback;
    }

    /**
     * The text elements of the list under {@code key}, or empty when there is no list there.
     *
     * <p>An absent list, which leaves the context's own in place, is told apart from an empty one.
     * An element of another type is dropped rather than carried, so the caller cannot be handed a
     * {@code List<String>} that throws on iteration.</p>
     */
    private static Optional<List<String>> strings(Map<String, Object> map, String key,
                                        LoggingCommandSupport log) {
        Object value = map.get(key);
        if (!(value instanceof List<?> list)) {
            wrongType(value, key, log);
            return Optional.empty();
        }
        List<String> kept = new ArrayList<>();
        for (Object element : list) {
            if (element instanceof String text) {
                kept.add(text);
            } else {
                wrongType(element, key + " entry", log);
            }
        }
        return Optional.of(kept);
    }

    /**
     * The text-to-text entries of the map under {@code key}, or empty when there is no map there.
     * An entry of another type is dropped, for the reason {@link #strings} gives.
     */
    private static Optional<Map<String, String>> pairs(Map<String, Object> map, String key,
                                             LoggingCommandSupport log) {
        Object value = map.get(key);
        if (!(value instanceof Map<?, ?> given)) {
            wrongType(value, key, log);
            return Optional.empty();
        }
        Map<String, String> kept = new HashMap<>();
        for (Map.Entry<?, ?> entry : given.entrySet()) {
            if (entry.getKey() instanceof String name && entry.getValue() instanceof String path) {
                kept.put(name, path);
            } else {
                wrongType(entry.getValue(), key + " entry", log);
            }
        }
        return Optional.of(kept);
    }

    /**
     * Reports a value that is present but of the wrong type. An absent value is not wrong -- most of
     * these keys are only written once the run reaches the step that sets them.
     */
    private static void wrongType(Object value, String key, LoggingCommandSupport log) {
        if (value != null && log != null) {
            log.logWarning("Context Deserialization",
                           "Ignoring " + key + ": expected a different type, got "
                           + value.getClass().getSimpleName());
        }
    }
}
