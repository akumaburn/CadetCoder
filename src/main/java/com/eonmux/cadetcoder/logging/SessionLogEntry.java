package com.eonmux.cadetcoder.logging;

import com.eonmux.cadetcoder.security.SecretRedactor;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * One thing that happened in a session, as it will be written down.
 *
 * <h2>Why everything is settled here</h2>
 *
 * <p>An entry is made on the thread that logged it and written much later by another one. What it
 * holds therefore has to be a value rather than a view of something still moving: the timestamp is
 * the moment of the event and not the moment the queue drained, and the exception is rendered while
 * the thread that threw it is still where it threw it.</p>
 *
 * <p>Masking happens here for the same reason it happens once rather than at each writer. The
 * session log is on by default and readable by anyone who can read the home directory, and two
 * writers -- the readable line and the JSON record -- would each have to remember the rule. A rule
 * that every writer must remember is the arrangement that let a key through in the first place.
 * The constructor is private so that no entry exists that did not pass through it.</p>
 *
 * <p>Immutable.</p>
 */
final class SessionLogEntry {

    private final long                sequence;
    private final LocalDateTime       timestamp;
    private final LogEntryType        type;
    private final String              source;
    private final String              message;
    private final Map<String, String> metadata;
    private final LoggedFailure       failure;

    private SessionLogEntry(long sequence, SessionEvent event) {
        this.sequence  = sequence;
        this.timestamp = LocalDateTime.now();
        this.type      = event.type();
        this.source    = event.source();
        this.message   = SecretRedactor.redact(event.message());
        this.metadata  = redacted(event.metadata());
        this.failure   = LoggedFailure.of(event.exception());
    }

    /**
     * Records an event, masked and timestamped as of now.
     *
     * @param sequence its place in the session, counted by the logger
     * @param event    what happened, in the caller's own words
     * @return the entry to be written
     */
    static SessionLogEntry of(long sequence, SessionEvent event) {
        return new SessionLogEntry(sequence, event);
    }

    /**
     * Copies a metadata map with every value masked.
     *
     * <p>A copy, and one nobody can change afterwards: the caller keeps its own map and goes on
     * using it, and the writer reads this one on another thread long after.</p>
     *
     * @param metadata the caller's map; {@code null} is an empty map
     * @return a map of the same keys with masked values
     */
    private static Map<String, String> redacted(Map<String, String> metadata) {
        Map<String, String> copy = new HashMap<>();
        if (metadata != null) {
            metadata.forEach((key, value) -> copy.put(key, SecretRedactor.redact(value)));
        }
        return Collections.unmodifiableMap(copy);
    }

    /** @return the entry's place in the session */
    long sequence() {
        return sequence;
    }

    /** @return when the event happened */
    LocalDateTime timestamp() {
        return timestamp;
    }

    /** @return what kind of event it was */
    LogEntryType type() {
        return type;
    }

    /** @return the part of the tool it came from */
    String source() {
        return source;
    }

    /** @return what was said about it, masked */
    String message() {
        return message;
    }

    /** @return what else was recorded, masked; unmodifiable and never {@code null} */
    Map<String, String> metadata() {
        return metadata;
    }

    /** @return the failure it reports, or {@code null} when it reports none */
    LoggedFailure failure() {
        return failure;
    }

    /**
     * A failure as it may be recorded: rendered and masked once, when the entry was made.
     *
     * <p>Held instead of the live {@link Throwable} because the writer reads it long after the
     * throwing thread moved on, and because what it renders should be a value rather than an object
     * someone else still holds.</p>
     *
     * @param type       the exception's simple class name
     * @param message    its message, masked
     * @param stackTrace its whole stack trace, masked
     */
    record LoggedFailure(String type, String message, String stackTrace) {

        /**
         * @param exception the failure to record; {@code null} means there was none
         * @return the recordable form, or {@code null}
         */
        static LoggedFailure of(Throwable exception) {
            if (exception == null) {
                return null;
            }
            StringWriter rendered = new StringWriter();
            exception.printStackTrace(new PrintWriter(rendered));
            return new LoggedFailure(exception.getClass().getSimpleName(),
                                     SecretRedactor.redact(exception.getMessage()),
                                     SecretRedactor.redact(rendered.toString()));
        }
    }
}
