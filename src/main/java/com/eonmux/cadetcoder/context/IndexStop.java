package com.eonmux.cadetcoder.context;

import org.apache.lucene.util.ThreadInterruptedException;

import java.io.InterruptedIOException;
import java.nio.channels.ClosedByInterruptException;

/**
 * A request to stop that reached the index as a failure.
 *
 * <p>A stop is the thread being interrupted, and it reaches index code in one of two shapes: Lucene
 * catches the {@link InterruptedException} of a wait and throws its unchecked
 * {@link ThreadInterruptedException}, without raising the thread's flag again; and a file channel
 * closed by the interrupt throws {@link ClosedByInterruptException}. Neither says anything about
 * the index or the file in hand, so neither may be answered as an unreadable index (which is
 * discarded) or an unreadable file (which is skipped): the thread's flag is raised again, so whoever
 * asked can see the stop, and the work ends as stopped.</p>
 *
 * <p>Stateless, and safe to use from any thread.</p>
 */
final class IndexStop {

    private IndexStop() {
    }

    /**
     * Raises the calling thread's interrupt flag again and says what was stopped.
     *
     * @param what  what the stop cut short, as the start of a sentence
     * @param cause the failure the stop arrived as
     * @return the stop, as the {@link java.io.IOException} the index's callers already handle
     */
    static InterruptedIOException stopped(String what, Exception cause) {
        Thread.currentThread().interrupt();
        InterruptedIOException stop = new InterruptedIOException(what + " was stopped");
        stop.initCause(cause);
        return stop;
    }
}
