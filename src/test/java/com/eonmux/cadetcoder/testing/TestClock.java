package com.eonmux.cadetcoder.testing;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A clock that stands still until the test moves it.
 *
 * <p>Code that decides by the time -- an expiry, a timer coming due, a cache going stale, how long
 * a job has run -- is handed this in place of the system clock, so a test states the moment it is
 * about instead of waiting for it to arrive. A wait long enough to cross a boundary is slow, and
 * one short enough to be cheap crosses it only on a fast machine.</p>
 *
 * <p>A clock made {@link #ticking} moves itself instead, by the same step at every reading. It is
 * for code that waits on the clock on the test's own thread -- a wait that gives up after a number
 * of seconds -- which no test could move while it waits.</p>
 *
 * <p>Thread-safe: the moment is held in an atomic reference, so code under test may read it on
 * another thread while the test moves it.</p>
 */
public final class TestClock extends Clock {

    /** A moment with nothing special about it, for tests that only need the clock to stand still. */
    public static final Instant DEFAULT_START = Instant.parse("2026-03-01T09:00:00Z");

    private final AtomicReference<Instant> now;
    private final ZoneId                   zone;

    /** How far each reading moves the clock; zero for one that stands still. */
    private final Duration step;

    private TestClock(AtomicReference<Instant> now, ZoneId zone, Duration step) {
        this.now  = now;
        this.zone = zone;
        this.step = step;
    }

    /**
     * A clock standing at {@code start}, in UTC.
     *
     * @param start the moment it reads until it is moved
     * @return the clock
     */
    public static TestClock at(Instant start) {
        return new TestClock(new AtomicReference<>(start), ZoneOffset.UTC, Duration.ZERO);
    }

    /** @return a clock standing at {@link #DEFAULT_START}, in UTC */
    public static TestClock standing() {
        return at(DEFAULT_START);
    }

    /**
     * A clock starting at {@link #DEFAULT_START}, in UTC, on which every reading is {@code step}
     * after the one before it.
     *
     * @param step how much time passes between one reading and the next
     * @return the clock
     */
    public static TestClock ticking(Duration step) {
        return new TestClock(new AtomicReference<>(DEFAULT_START), ZoneOffset.UTC, step);
    }

    /**
     * Moves the clock forward.
     *
     * @param elapsed how much time passes
     * @return the moment it reads now
     */
    public Instant advance(Duration elapsed) {
        return now.updateAndGet(moment -> moment.plus(elapsed));
    }

    /**
     * Puts the clock at a moment, which may be earlier than the one it reads.
     *
     * @param moment the moment it reads from now on
     */
    public void set(Instant moment) {
        now.set(moment);
    }

    @Override
    public Instant instant() {
        return step.isZero() ? now.get() : now.getAndUpdate(moment -> moment.plus(step));
    }

    @Override
    public ZoneId getZone() {
        return zone;
    }

    /** The same moving moment, read in another zone: moving either moves both. */
    @Override
    public Clock withZone(ZoneId other) {
        return new TestClock(now, other, step);
    }
}
