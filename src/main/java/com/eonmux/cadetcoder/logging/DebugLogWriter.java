package com.eonmux.cadetcoder.logging;

import java.nio.file.Path;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The thread that writes the debug log, and the queue it drains.
 *
 * <p>Thread-safe: any thread may queue a line; the writer thread alone takes them, and
 * {@link DebugLogFile} guards the file itself.</p>
 */
final class DebugLogWriter {

    /** How many lines may wait to be written before a logging thread waits for room. */
    private static final int QUEUE_CAPACITY = 15000;

    /** How long stopping lets the writer finish what is already queued. */
    private static final long SHUTDOWN_DRAIN_MS = 5_000L;

    /** How often the queue is looked at while it drains. */
    private static final long DRAIN_POLL_MS = 10L;

    /** How long stopping waits for the writer to notice it has been stopped. */
    private static final long JOIN_TIMEOUT_MS = 5_000L;

    private final BlockingQueue<DebugLogEntry> queue   = new LinkedBlockingQueue<>(QUEUE_CAPACITY);
    private final AtomicBoolean                running = new AtomicBoolean(true);
    private final DebugLogFile                 file;
    private final Thread                       thread;

    private DebugLogWriter(DebugLogFile file) {
        this.file   = file;
        this.thread = new Thread(this::drain, "DebugLogger");
        this.thread.setDaemon(true);
    }

    /**
     * Starts a writer thread for the file.
     *
     * @param file the debug log to write
     * @return the running writer
     */
    static DebugLogWriter start(DebugLogFile file) {
        DebugLogWriter writer = new DebugLogWriter(file);
        writer.thread.start();
        return writer;
    }

    /** @return the first file of the log this writes */
    Path path() {
        return file.path();
    }

    /**
     * Queues a line, waiting for room if the writer is behind.
     *
     * @param entry the line
     * @throws InterruptedException if the wait for room is interrupted
     */
    void put(DebugLogEntry entry) throws InterruptedException {
        queue.put(entry);
    }

    private void drain() {
        while (running.get() || !queue.isEmpty()) {
            try {
                DebugLogEntry entry = queue.take();
                file.write(entry.format(), entry.maskedTrace());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    /**
     * Stops the writer, having first let it finish what is already queued, and closes the file.
     *
     * <h2>Why it is not simply interrupted</h2>
     *
     * <p>The writer spends its life blocked in {@code take()} waiting for the next entry, so an
     * interrupt is how it is woken. Sent as the first thing shutdown does, it is also how
     * everything still waiting is thrown away: the loop breaks on the interrupt instead of
     * draining, and the entries lost are the newest ones -- which, in a shutdown that follows a
     * failure, are the only ones anybody wants to read. Draining is what the loop already knows how
     * to do once {@code running} is false; the interrupt is what happens when it has had its
     * moment and is still not finished.</p>
     */
    void stop() {
        running.set(false);
        awaitDrain();
        thread.interrupt();
        try {
            thread.join(JOIN_TIMEOUT_MS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        file.close();
    }

    /** Waits, for a bounded time, for the writer to empty the queue. */
    private void awaitDrain() {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(SHUTDOWN_DRAIN_MS);
        while (!queue.isEmpty() && System.nanoTime() - deadline < 0) {
            try {
                Thread.sleep(DRAIN_POLL_MS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }
}
