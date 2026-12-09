package com.eonmux.cadetcoder.harness.ledger;

import com.eonmux.cadetcoder.harness.Json;
import com.eonmux.cadetcoder.harness.env.Environment;
import com.eonmux.cadetcoder.harness.env.StepOutcome;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One thing that really happened, as it is written down forever.
 *
 * <h2>Two lives</h2>
 *
 * <p>A transition starts as a {@link #proposal} -- what an environment just reported -- with no
 * index, no moment and no place in the chain. {@link Ledger#append} seals it: it takes the next
 * index, the moment it was written down, the current head as its {@link #prevHash()}, and a
 * {@link #hash()} over everything else. After that nothing about it may change, which is why every
 * value it holds is frozen rather than copied.</p>
 *
 * <h2>Why the prediction's verdict is stored</h2>
 *
 * <p>{@link #predicted()} is what a model said would happen and {@link #predictionHeld()} is whether
 * it did. Recomputing the second from the first would only work while every prediction is an exact
 * observation; a prediction may instead be a set of named constraints, which nothing later can
 * re-evaluate. The gate writes down the verdict it reached at the moment it checked.</p>
 */
public final class Transition {

    /** How many hex characters of the SHA-256 identify a transition. */
    static final int HASH_LENGTH = 32;

    private final int                 index;
    private final int                 episode;
    private final Object              obsBefore;
    private final Object              action;
    private final Object              obsAfter;
    private final Map<String, Object> flags;
    private final Map<String, Object> info;
    private final String              timestamp;
    private final String              modelHash;
    private final Object              predicted;
    private final Boolean             predictionHeld;
    private final String              note;
    private final String              prevHash;
    private final String              hash;

    private Transition(int index, int episode, Object obsBefore, Object action, Object obsAfter,
                       Map<?, ?> flags, Map<?, ?> info, String timestamp,
                       String modelHash, Object predicted, Boolean predictionHeld, String note,
                       String prevHash, String hash) {
        this.index          = index;
        this.episode        = episode;
        this.obsBefore      = Json.frozen(obsBefore);
        this.action         = Json.frozen(action);
        this.obsAfter       = Json.frozen(obsAfter);
        this.flags          = Json.frozenMap(flags);
        this.info           = Json.frozenMap(info);
        this.timestamp      = timestamp;
        this.modelHash      = modelHash;
        this.predicted      = Json.frozen(predicted);
        this.predictionHeld = predictionHeld;
        this.note           = note;
        this.prevHash       = prevHash;
        this.hash           = hash;
    }

    /**
     * A transition that happened but has not been recorded yet.
     *
     * @param episode   which episode it belongs to
     * @param obsBefore what could be seen before, or {@code null} for the first step of an episode
     * @param action    what was done
     * @param outcome   what the environment reported after it: what could be seen, its verdicts,
     *                  conventionally {@code goal} and {@code terminal}, and diagnostics, never
     *                  predicted and never checked
     * @return the unsealed transition
     */
    public static Transition proposal(int episode, Object obsBefore, Object action,
                                      StepOutcome outcome) {
        return new Transition(-1, episode, obsBefore, action, outcome.observation(),
                              outcome.flags(), outcome.info(), null, null,
                              null, null, null, null, null);
    }

    /**
     * The same transition, with what a model said would happen, which reality agreed with.
     *
     * @param modelHash which model made the claim
     * @param predicted the claim: an exact observation, or the description of the constraints
     * @return a copy carrying the prediction
     */
    public Transition predictedRightly(String modelHash, Object predicted) {
        return new Transition(index, episode, obsBefore, action, obsAfter, flags, info, timestamp,
                              modelHash, predicted, Boolean.TRUE, note, prevHash, hash);
    }

    /**
     * The same transition, with what a model said would happen, which reality contradicted.
     *
     * @param modelHash which model made the claim
     * @param predicted the claim: an exact observation, or the description of the constraints
     * @return a copy carrying the prediction
     */
    public Transition mispredicted(String modelHash, Object predicted) {
        return new Transition(index, episode, obsBefore, action, obsAfter, flags, info, timestamp,
                              modelHash, predicted, Boolean.FALSE, note, prevHash, hash);
    }

    /**
     * The same transition, with a line of context for whoever reads the ledger later.
     *
     * @param text the note
     * @return a copy carrying it
     */
    public Transition annotated(String text) {
        return new Transition(index, episode, obsBefore, action, obsAfter, flags, info, timestamp,
                              modelHash, predicted, predictionHeld, text, prevHash, hash);
    }

    /**
     * Fixes this transition's place in the chain and the moment it was written down, and hashes it.
     * Only {@link Ledger} may do this.
     */
    Transition sealed(int position, String previous, Instant writtenAt) {
        String     stamp  = writtenAt.toString();
        Transition placed = new Transition(position, episode, obsBefore, action, obsAfter, flags,
                                           info, stamp, modelHash, predicted, predictionHeld,
                                           note, previous, null);
        return new Transition(position, episode, obsBefore, action, obsAfter, flags, info, stamp,
                              modelHash, predicted, predictionHeld, note, previous,
                              Json.digest(placed.payload(), HASH_LENGTH));
    }

    /** Everything the hash covers: the whole transition except the hash itself. */
    private Map<String, Object> payload() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("index", index);
        payload.put("episode", episode);
        payload.put("obs_before", obsBefore);
        payload.put("action", action);
        payload.put("obs_after", obsAfter);
        payload.put("flags", flags);
        payload.put("info", info);
        payload.put("ts", timestamp);
        payload.put("model_hash", modelHash);
        payload.put("predicted", predicted);
        payload.put("prediction_held", predictionHeld);
        payload.put("note", note);
        payload.put("prev_hash", prevHash);
        return payload;
    }

    /** The record as it appears on one line of the ledger file. */
    Map<String, Object> toValue() {
        Map<String, Object> value = payload();
        value.put("hash", hash);
        return value;
    }

    /**
     * Reads back one line of the ledger file, without checking its chain or its hash.
     *
     * @throws LedgerException if a field holds a value of the wrong kind, which only a damaged or
     *                         hand-edited line can
     */
    static Transition fromValue(Map<?, ?> value) {
        return new Transition(
                asInt(value, "index"),
                asInt(value, "episode"),
                value.get("obs_before"),
                value.get("action"),
                value.get("obs_after"),
                field(value, "flags", Map.class, "an object"),
                field(value, "info", Map.class, "an object"),
                field(value, "ts", String.class, "text"),
                field(value, "model_hash", String.class, "text"),
                value.get("predicted"),
                field(value, "prediction_held", Boolean.class, "true or false"),
                field(value, "note", String.class, "text"),
                field(value, "prev_hash", String.class, "text"),
                field(value, "hash", String.class, "text"));
    }

    /** One numeric field of a record read back, which every record has. */
    private static int asInt(Map<?, ?> value, String name) {
        Object found = value.get(name);
        if (!(found instanceof Number number)) {
            throw new LedgerException("its " + name + " field must be a number, not " + found);
        }
        return number.intValue();
    }

    /**
     * One field of a record read back, which is absent or of the kind it was written as.
     *
     * @param kind how the expected kind is named to the person reading the failure
     */
    private static <T> T field(Map<?, ?> value, String name, Class<T> type, String kind) {
        Object found = value.get(name);
        if (found != null && !type.isInstance(found)) {
            throw new LedgerException("its " + name + " field must be " + kind + ", not " + found);
        }
        return type.cast(found);
    }

    /** Whether the hash on the record still matches the record. */
    boolean intact() {
        return hash != null && hash.equals(Json.digest(payload(), HASH_LENGTH));
    }

    /** Whether this transition started an episode rather than acting within one. */
    public boolean isReset() {
        return Json.equal(action, Environment.RESET_ACTION);
    }

    /** Whether the environment said the goal was reached here. */
    public boolean reachedGoal() {
        return Json.truthy(flags.get(StepOutcome.GOAL_FLAG));
    }

    /** Whether the environment said the episode could not continue past here. */
    public boolean endedEpisode() {
        return Json.truthy(flags.get(StepOutcome.TERMINAL_FLAG));
    }

    /** Where this transition sits in the ledger, counting from 0. */
    public int index() {
        return index;
    }

    /** Which episode it happened in; a reset starts the next one. */
    public int episode() {
        return episode;
    }

    /** What the environment reported before the action. */
    public Object obsBefore() {
        return obsBefore;
    }

    /** What was done. */
    public Object action() {
        return action;
    }

    /** What the environment reported after it. */
    public Object obsAfter() {
        return obsAfter;
    }

    /** The signals the environment raised with the step, such as the goal being reached. */
    public Map<String, Object> flags() {
        return flags;
    }

    /** Whatever else the environment said about the step, which nothing is checked against. */
    public Map<String, Object> info() {
        return info;
    }

    /** When it was written down, or {@code null} on a proposal, which has not been yet. */
    public String timestamp() {
        return timestamp;
    }

    /** The digest of the model that predicted this step, or {@code null} when none did. */
    public String modelHash() {
        return modelHash;
    }

    /** What that model said would be observed, or {@code null} when it said nothing. */
    public Object predicted() {
        return predicted;
    }

    /** Whether the prediction held, or {@code null} when nothing predicted this step. */
    public Boolean predictionHeld() {
        return predictionHeld;
    }

    /** Why the step was taken, in the agent's words. */
    public String note() {
        return note;
    }

    /** The hash of the transition before it, which is what chains the ledger. */
    public String prevHash() {
        return prevHash;
    }

    /** The hash of this transition, which the next one carries as its {@link #prevHash()}. */
    public String hash() {
        return hash;
    }

    @Override
    public String toString() {
        return "#" + index + " ep" + episode + " " + Json.canonical(action)
               + " -> " + Json.canonical(obsAfter);
    }
}
