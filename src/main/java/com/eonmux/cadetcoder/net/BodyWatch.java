package com.eonmux.cadetcoder.net;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Watches a response body being read, and closes it when the exchange runs out of time or the
 * reading thread is interrupted.
 *
 * <p>A blocking {@code read()} on a body cannot be timed out directly. Closing the stream under it
 * is what unblocks a read parked on a silent socket, so the watch does exactly that -- once the
 * deadline has passed, or once the user interrupted the reader and nothing else would ever notice.
 * The read then fails with an {@link IOException}, which {@link #expired()} tells apart from an
 * ordinary transport failure.</p>
 *
 * <p>Opened by the thread that reads the body, and closed by it when the read is over, in a
 * try-with-resources block. The check itself runs on one shared daemon thread; the deadline it
 * compares against is fixed when the watch opens, and the stream it closes is safe to close from
 * another thread.</p>
 */
final class BodyWatch implements AutoCloseable {

    /**
     * One daemon thread for every body's watch. Scheduled once a second per body, it does nothing
     * but compare two clocks and close a stream when one of them runs out.
     */
    private static final ScheduledExecutorService WATCH = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "cadet-stream-watch");
        t.setDaemon(true);
        return t;
    });

    private final long               deadlineNanos;
    private final int                deadlineSeconds;
    private final ScheduledFuture<?> check;

    private BodyWatch(long deadlineNanos, int deadlineSeconds, ScheduledFuture<?> check) {
        this.deadlineNanos   = deadlineNanos;
        this.deadlineSeconds = deadlineSeconds;
        this.check           = check;
    }

    /**
     * Starts watching a body read by the calling thread.
     *
     * @param body            the body being read
     * @param deadlineSeconds ceiling for the whole read; values below one are read as one
     * @return the watch, to be closed when the read is over
     */
    static BodyWatch over(InputStream body, int deadlineSeconds) {
        int    seconds  = Math.max(1, deadlineSeconds);
        long   deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        Thread reader   = Thread.currentThread();
        ScheduledFuture<?> check = WATCH.scheduleAtFixedRate(() -> {
            if (System.nanoTime() - deadline >= 0 || reader.isInterrupted()) {
                closeQuietly(body);
            }
        }, 1, 1, TimeUnit.SECONDS);
        return new BodyWatch(deadline, seconds, check);
    }

    /** @return whether the deadline has passed, which is why a read failed if it failed now */
    boolean expired() {
        return System.nanoTime() - deadlineNanos >= 0;
    }

    /** @return the deadline the watch enforces, in seconds, for the failure that names it */
    int seconds() {
        return deadlineSeconds;
    }

    /** Stops watching. The body itself is the reader's to close. */
    @Override
    public void close() {
        check.cancel(false);
    }

    /**
     * Closes a body, ignoring a failure to: it is being given up on either way.
     *
     * @param body the body to close
     */
    private static void closeQuietly(InputStream body) {
        try {
            body.close();
        } catch (IOException ignored) {
            // The socket is going away either way; a failure to close it changes nothing.
        }
    }
}
