package com.eonmux.cadetcoder.git;

import java.time.Clock;
import java.time.Duration;

/**
 * Work run later on a thread of its own: once after a delay, or again and again at a fixed rate,
 * and the clock that work reads the time from.
 *
 * <h2>Why the auto-commit scheduler is handed this rather than making an executor</h2>
 *
 * <p>Every decision the scheduler makes is about time: a commit every interval, and one commit
 * once a burst of changes has been quiet for a few seconds. With an executor of its own, the only
 * way to see either decision was to wait for it on the wall clock, which is slow at the real delay
 * and flaky at a shortened one. Handed this, a test moves time itself and sees the commit the
 * moment the delay is over.</p>
 *
 * <h2>Why it tells the time as well</h2>
 *
 * <p>A commit made on the interval names the moment it was made. Time that moves when the test
 * says must be the same time the commit reads, or a commit made at the end of a ten-minute wait
 * would be stamped with the moment the wait began.</p>
 *
 * <p>Implementations are thread-safe: work is scheduled from the watch thread and stopped from the
 * thread that stops the scheduler.</p>
 */
public interface DelayedWork {

    /** Work that was scheduled, which can be called off before it starts. */
    @FunctionalInterface
    interface Pending {

        /** Calls the work off if it has not started; work already running is left to finish. */
        void cancel();
    }

    /** @return what the work reads the time from, which moves as the delays pass */
    Clock clock();

    /**
     * Runs work once, after a delay.
     *
     * @param delay how long to wait before running it
     * @param work  what to run
     * @return what calls it off
     */
    Pending after(Duration delay, Runnable work);

    /**
     * Runs work every period, the first time one period from now.
     *
     * @param period how long from one run to the next
     * @param work   what to run
     * @return what calls it off
     */
    Pending every(Duration period, Runnable work);

    /**
     * Calls off everything that has not started, and waits for what has.
     *
     * <p>Work still running when the patience runs out is interrupted. Nothing is run after this
     * returns.</p>
     *
     * @param patience how long to wait for work already running
     * @return whether everything had ended within the patience
     * @throws InterruptedException if the calling thread is interrupted while it waits; the work
     *                              still running is interrupted too
     */
    boolean stop(Duration patience) throws InterruptedException;

    /**
     * @param clock what the work reads the time from
     * @return work run on one thread made for it, which {@link #stop} ends
     */
    static DelayedWork onItsOwnThread(Clock clock) {
        return new ExecutorDelayedWork(clock);
    }
}
