package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.session.SessionStore;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * What the session keeps about the files a command writes: the session itself, saved before a
 * write so the write can be undone, and the files the session has seen, which a file changed must
 * be among and a file written joins.
 *
 * <p>Immutable; both parts are the run's own and are thread-safe.</p>
 *
 * @param sessions the run's session, saved before a file is written
 * @param reads    the files the session has seen
 */
public record SessionFiles(Supplier<SessionStore> sessions, ReadBeforeEdit reads) {

    /** Refuses a missing part, which the first write would otherwise fail on. */
    public SessionFiles {
        Objects.requireNonNull(sessions, "sessions");
        Objects.requireNonNull(reads, "reads");
    }
}
