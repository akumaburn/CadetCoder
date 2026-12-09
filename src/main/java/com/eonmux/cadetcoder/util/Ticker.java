package com.eonmux.cadetcoder.util;

import java.time.Duration;

/**
 * Where elapsed time is read from: a count of nanoseconds that only ever moves forward.
 *
 * <h2>Why durations are not measured on a {@link java.time.Clock}</h2>
 *
 * <p>A clock tells the date and the time of day, and it can be set: NTP corrects it, a machine
 * that sleeps and wakes moves it on, a person changes it by hand. A duration taken from two of its
 * readings is then negative, or hours too long, and a time allowance, a cache's age or a deadline
 * measured that way expires at once or never. A ticker has no date and no zone; it counts from an
 * arbitrary origin, so a single reading means nothing and the difference between two readings is
 * how much time passed between them.</p>
 *
 * <p>The program is given {@code System::nanoTime} by its composition root. A test gives a ticker
 * it moves itself, so that it states how much time passed rather than waiting for it to pass.</p>
 *
 * <p>An implementation must be safe to read from any thread.</p>
 */
@FunctionalInterface
public interface Ticker {

    /**
     * The current reading.
     *
     * @return nanoseconds since an arbitrary origin that stays fixed for the life of the process;
     *         compare readings only by subtracting one from another, since the count may overflow
     */
    long nanos();

    /**
     * How much time passed since an earlier reading.
     *
     * @param startNanos an earlier reading of this ticker
     * @return the time passed since then
     */
    default Duration since(long startNanos) {
        return Duration.ofNanos(nanos() - startNanos);
    }
}
