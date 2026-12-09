package com.eonmux.cadetcoder.logging;

import java.util.Map;

/**
 * Something that happened in a session, as the caller describes it, before it is masked,
 * numbered and timestamped as a {@link SessionLogEntry}.
 *
 * <p>Lives only on the thread that logged it, for the moment between the call and the entry.</p>
 *
 * @param type      what kind of event it was
 * @param source    the part of the tool it came from
 * @param message   what to say about it, in the caller's own words
 * @param metadata  anything else worth keeping; {@code null} is nothing
 * @param exception the failure it reports; {@code null} if it reports none
 */
record SessionEvent(LogEntryType type, String source, String message,
                    Map<String, String> metadata, Throwable exception) {

    /**
     * An event that reports no failure.
     *
     * @param type     what kind of event it was
     * @param source   the part of the tool it came from
     * @param message  what to say about it
     * @param metadata anything else worth keeping; {@code null} is nothing
     * @return the event
     */
    static SessionEvent of(LogEntryType type, String source, String message,
                           Map<String, String> metadata) {
        return new SessionEvent(type, source, message, metadata, null);
    }

    /**
     * An error, with the exception behind it.
     *
     * @param source    the part of the tool it came from
     * @param message   what went wrong
     * @param exception the cause; {@code null} if there is none
     * @return the event
     */
    static SessionEvent failure(String source, String message, Throwable exception) {
        return new SessionEvent(LogEntryType.ERROR, source, message, null, exception);
    }
}
