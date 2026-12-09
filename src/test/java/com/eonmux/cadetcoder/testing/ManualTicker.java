package com.eonmux.cadetcoder.testing;

import com.eonmux.cadetcoder.util.Ticker;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

/**
 * A ticker that stands still until the test moves it.
 *
 * <p>Code that measures how much time passed -- a time allowance, how long a failure is
 * remembered, how long a job has run, a wait that gives up -- is handed this in place of
 * {@code System::nanoTime}, so a test states how much time passed instead of waiting for it.</p>
 *
 * <p>A ticker made {@link #ticking} moves itself instead, by the same step at every reading. It is
 * for code that waits on the ticker on the test's own thread, which no test could move while it
 * waits.</p>
 *
 * <p>It starts far from zero, so code that takes a reading of zero to mean "never" is caught out:
 * zero is as ordinary a reading of a ticker as any other.</p>
 *
 * <p>Thread-safe: the reading is atomic, so code under test may read it on another thread while
 * the test moves it.</p>
 */
public final class ManualTicker implements Ticker {

    /** The first reading: arbitrary, as {@code System.nanoTime}'s origin is. */
    private static final long START = 7_000_000_000_000L;

    private final AtomicLong now = new AtomicLong(START);

    /** How far each reading moves the ticker; zero for one that stands still. */
    private final long stepNanos;

    private ManualTicker(long stepNanos) {
        this.stepNanos = stepNanos;
    }

    /** @return a ticker that reads the same until it is moved */
    public static ManualTicker standing() {
        return new ManualTicker(0L);
    }

    /**
     * A ticker on which every reading is {@code step} after the one before it.
     *
     * @param step how much time passes between one reading and the next
     * @return the ticker
     */
    public static ManualTicker ticking(Duration step) {
        return new ManualTicker(step.toNanos());
    }

    /**
     * Lets time pass.
     *
     * @param elapsed how much time passes
     */
    public void advance(Duration elapsed) {
        now.addAndGet(elapsed.toNanos());
    }

    @Override
    public long nanos() {
        return now.getAndAdd(stepNanos);
    }
}
