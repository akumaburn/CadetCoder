package com.eonmux.cadetcoder.ai.providers;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The headers a connector sends the conversation's session id under, and where the id is read.
 *
 * <p>A connector that names no header never reads an id. One that names some and was put in no
 * session would send a request its gateway refuses, so asking it for the headers fails instead.</p>
 *
 * <p>Immutable; the id is read each time the headers are asked for.</p>
 */
final class SessionHeaders {

    /** No headers, and no session. */
    static final SessionHeaders NONE = new SessionHeaders(List.of(), null);

    private final List<String>     names;
    /** The id of the session the requests belong to; {@code null} when put in none. */
    private final Supplier<String> id;

    private SessionHeaders(List<String> names, Supplier<String> id) {
        this.names = List.copyOf(names);
        this.id    = id;
    }

    /**
     * @param headerNames the headers to carry the id in; {@code null} for none
     * @return these, under those names
     */
    SessionHeaders named(List<String> headerNames) {
        return new SessionHeaders(headerNames == null ? List.of() : headerNames, id);
    }

    /**
     * @param sessionId the id of the session the requests belong to
     * @return these, carrying that session's id
     */
    SessionHeaders in(Supplier<String> sessionId) {
        return new SessionHeaders(names, sessionId);
    }

    /** @return the header names; empty when there are none */
    List<String> names() {
        return names;
    }

    /**
     * Each header with the session's id as its value.
     *
     * @param connectorId the connector they are sent for, as a failure names it
     * @return the headers; empty when there are none
     * @throws IllegalStateException when there are some and no session to read the id from
     */
    Map<String, String> values(String connectorId) {
        if (names.isEmpty()) {
            return Map.of();
        }
        if (id == null) {
            throw new IllegalStateException("The connector '" + connectorId
                                            + "' names its conversation but was given no session");
        }
        String              value   = id.get();
        Map<String, String> headers = new LinkedHashMap<>();
        names.forEach(name -> headers.put(name, value));
        return headers;
    }
}
