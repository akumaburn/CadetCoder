package com.eonmux.cadetcoder.git;

import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * {@link DelayedWork} on one scheduled thread.
 *
 * <p>One thread is enough: the scheduler commits either on an interval or after changes, never
 * both, and two commits at once would only contend for the same index.</p>
 *
 * <p>Thread-safe, as the executor is.</p>
 */
final class ExecutorDelayedWork implements DelayedWork {

    private final ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1);
    /** What the work reads the time from. */
    private final Clock                       clock;

    /**
     * Makes the thread's executor.
     *
     * <p>A delayed commit still waiting when the scheduler stops is called off rather than run.
     * The program is on its way out by then, and a commit made after it said the scheduler had
     * stopped would be one nobody was told about.</p>
     *
     * @param clock what the work reads the time from
     */
    ExecutorDelayedWork(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
        executor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
    }

    @Override
    public Clock clock() {
        return clock;
    }

    @Override
    public Pending after(Duration delay, Runnable work) {
        Future<?> scheduled = executor.schedule(work, delay.toMillis(), TimeUnit.MILLISECONDS);
        return () -> scheduled.cancel(false);
    }

    @Override
    public Pending every(Duration period, Runnable work) {
        long      millis    = period.toMillis();
        Future<?> scheduled = executor.scheduleAtFixedRate(work, millis, millis, TimeUnit.MILLISECONDS);
        return () -> scheduled.cancel(false);
    }

    @Override
    public boolean stop(Duration patience) throws InterruptedException {
        executor.shutdown();
        try {
            if (executor.awaitTermination(patience.toMillis(), TimeUnit.MILLISECONDS)) {
                return true;
            }
            executor.shutdownNow();
            return false;
        } catch (InterruptedException e) {
            executor.shutdownNow();
            throw e;
        }
    }
}
