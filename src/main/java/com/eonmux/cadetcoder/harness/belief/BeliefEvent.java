package com.eonmux.cadetcoder.harness.belief;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One line of the belief log: something that happened to one belief.
 *
 * <h2>Why the log is events and the beliefs are replayed</h2>
 *
 * <p>The state of a belief is a summary; how it got there is the part that stops the agent going
 * round the same loop twice. Writing the events and deriving the state means a claim that was made,
 * supported twice, then refuted still reads that way months later, and it means a crashed run
 * resumes from the last complete line rather than from a half-written snapshot of everything.</p>
 *
 * <h2>Why the factories leave the moment out</h2>
 *
 * <p>An event says what happened; when it happened is the moment it is written down, and that is
 * the {@link BeliefStore}'s to read off its clock. Each factory therefore makes an event at
 * {@link #UNSTAMPED}, and the store {@linkplain #writtenAt stamps} it as it writes it.</p>
 *
 * @param kind        what happened
 * @param id          the belief it happened to
 * @param text        the claim, on an {@link BeliefEventKind#ADD} only
 * @param status      whether the addition was a claim or a question, on an add only
 * @param ledgerLength how long the ledger was, on an add only
 * @param evidence    ledger indices, on an add, an evidence, a refute or a resolve
 * @param tags        what it is about, on an add only
 * @param reason      why it was refuted, on a refute only
 * @param answer      what answered it, on a resolve only
 * @param supersedes  what the new claim replaces, on an add that replaces something
 * @param replacement what replaced the belief, on a supersede only
 * @param at          when it happened, in epoch milliseconds, or {@link #UNSTAMPED} when that is
 *                    not known
 */
public record BeliefEvent(BeliefEventKind kind, String id, String text, BeliefStatus status,
                          int ledgerLength, List<Integer> evidence, List<String> tags,
                          String reason, String answer, String supersedes, String replacement,
                          long at) {

    /**
     * The moment of an event that has not been written down yet, and of a line written before the
     * log recorded moments.
     */
    public static final long UNSTAMPED = 0L;

    public BeliefEvent {
        evidence = List.copyOf(evidence);
        tags = List.copyOf(tags);
    }

    /** A claim being written down, retiring {@code supersedes} unless that is {@code null}. */
    static BeliefEvent claimed(String id, Claim claim, int ledgerLength, String supersedes) {
        return new BeliefEvent(BeliefEventKind.ADD, id, claim.text(), BeliefStatus.ACTIVE,
                               ledgerLength, claim.evidence(), claim.tags(), null, null, supersedes,
                               null, UNSTAMPED);
    }

    /** A question being written down. */
    static BeliefEvent asked(String id, String text, int ledgerLength, List<String> tags) {
        return new BeliefEvent(BeliefEventKind.ADD, id, text, BeliefStatus.OPEN, ledgerLength,
                               List.of(), tags, null, null, null, null, UNSTAMPED);
    }

    /** More of the ledger named behind a claim. */
    static BeliefEvent evidence(String id, List<Integer> found) {
        return new BeliefEvent(BeliefEventKind.EVIDENCE, id, null, null, 0, found, List.of(),
                               null, null, null, null, UNSTAMPED);
    }

    /** A claim contradicted by what really happened. */
    static BeliefEvent refuted(String id, List<Integer> killedBy, String why) {
        return new BeliefEvent(BeliefEventKind.REFUTE, id, null, null, 0, killedBy, List.of(),
                               why, null, null, null, UNSTAMPED);
    }

    /** A question answered. */
    static BeliefEvent resolved(String id, String answer, List<Integer> from) {
        return new BeliefEvent(BeliefEventKind.RESOLVE, id, null, null, 0, from, List.of(),
                               null, answer, null, null, UNSTAMPED);
    }

    /** A claim retired in favour of a better one. */
    static BeliefEvent superseded(String id, String replacement) {
        return new BeliefEvent(BeliefEventKind.SUPERSEDE, id, null, null, 0, List.of(), List.of(),
                               null, null, null, replacement, UNSTAMPED);
    }

    /**
     * The same event, at the moment it is written down.
     *
     * @param moment when it happened, in epoch milliseconds
     * @return a copy carrying the moment; this one is left as it was
     */
    public BeliefEvent writtenAt(long moment) {
        return new BeliefEvent(kind, id, text, status, ledgerLength, evidence, tags, reason, answer,
                               supersedes, replacement, moment);
    }

    /**
     * The event as one line of the log.
     *
     * <p>Only the fields the kind actually uses are written, so a refute event does not carry an
     * empty text and a reader is never left wondering whether a blank field meant something.</p>
     */
    public Map<String, Object> toValue() {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("kind", kind.label());
        value.put("id", id);
        value.putAll(fieldsOfKind());
        value.put("at", at);
        return value;
    }

    /** The fields only an event of this kind carries, in the order they are written. */
    private Map<String, Object> fieldsOfKind() {
        Map<String, Object> value = new LinkedHashMap<>();
        switch (kind) {
            case ADD -> value.putAll(addition());
            case EVIDENCE -> value.put("evidence", evidence);
            case REFUTE -> {
                value.put("evidence", evidence);
                value.put("reason", reason);
            }
            case RESOLVE -> {
                value.put("answer", answer);
                value.put("evidence", evidence);
            }
            case SUPERSEDE -> value.put("replacement", replacement);
        }
        return value;
    }

    private Map<String, Object> addition() {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("text", text);
        value.put("status", status.label());
        value.put("ledger_length", ledgerLength);
        value.put("evidence", evidence);
        value.put("tags", tags);
        if (supersedes != null) {
            value.put("supersedes", supersedes);
        }
        return value;
    }

    /**
     * Reads one line of the log back.
     *
     * @param value the line as parsed
     * @return the event it records
     * @throws IllegalArgumentException if it is not an event this harness knows how to apply
     */
    public static BeliefEvent fromValue(Map<?, ?> value) {
        BeliefEventKind kind = BeliefEventKind.of(text(value, "kind"));
        String          id   = text(value, "id");
        return new BeliefEvent(kind, id,
                               (String) value.get("text"),
                               value.get("status") == null ? null
                                                           : BeliefStatus.of((String) value.get("status")),
                               number(value.get("ledger_length")),
                               indices(value.get("evidence")),
                               words(value.get("tags")),
                               (String) value.get("reason"),
                               (String) value.get("answer"),
                               (String) value.get("supersedes"),
                               (String) value.get("replacement"),
                               moment(value.get("at")));
    }

    private static String text(Map<?, ?> value, String key) {
        Object found = value.get(key);
        if (!(found instanceof String written) || written.isEmpty()) {
            throw new IllegalArgumentException("a belief event has to name its " + key);
        }
        return written;
    }

    private static int number(Object value) {
        return value instanceof Number found ? found.intValue() : 0;
    }

    private static long moment(Object value) {
        return value instanceof Number found ? found.longValue() : UNSTAMPED;
    }

    private static List<Integer> indices(Object value) {
        if (!(value instanceof List)) {
            return List.of();
        }
        List<Integer> found = new ArrayList<>();
        for (Object element : (List<?>) value) {
            if (!(element instanceof Number index)) {
                throw new IllegalArgumentException("a ledger index has to be a number, not "
                                                   + element);
            }
            found.add(index.intValue());
        }
        return found;
    }

    private static List<String> words(Object value) {
        if (!(value instanceof List)) {
            return List.of();
        }
        List<String> found = new ArrayList<>();
        for (Object element : (List<?>) value) {
            found.add(String.valueOf(element));
        }
        return found;
    }
}
