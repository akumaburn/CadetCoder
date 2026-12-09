package com.eonmux.cadetcoder.git;

import com.eonmux.cadetcoder.testing.TestClock;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Delayed work that runs only when the test moves time, on the test's own thread.
 *
 * <p>A test of a debounce or an interval states how much time passes and then asserts what ran,
 * instead of sleeping and hoping the scheduler's thread got there first. Work runs in the order its
 * moments come, with the clock standing at each moment while it runs, so a commit message names
 * the moment the commit was made.</p>
 *
 * <p>Thread-safe, so a scheduler may schedule from another thread while the test moves time.</p>
 */
final class ManualDelayedWork implements DelayedWork {

    /**
     * Work waiting for its moment.
     *
     * @param id     what calls it off, kept across the runs of repeated work
     * @param at     when it runs next
     * @param period how long from one run to the next, or {@code null} for work that runs once
     * @param work   what runs
     */
    private record Scheduled(long id, Instant at, Duration period, Runnable work) {

        /** @return the same work, at its next moment */
        Scheduled next() {
            return new Scheduled(id, at.plus(period), period, work);
        }
    }

    private final TestClock       clock;
    private final List<Scheduled> waiting = new ArrayList<>();

    private long    issued;
    private boolean stopped;

    /** @param clock the time the work reads, which {@link #elapse} moves */
    ManualDelayedWork(TestClock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public Clock clock() {
        return clock;
    }

    @Override
    public synchronized Pending after(Duration delay, Runnable work) {
        return schedule(delay, null, work);
    }

    @Override
    public synchronized Pending every(Duration period, Runnable work) {
        return schedule(period, period, work);
    }

    @Override
    public synchronized boolean stop(Duration patience) {
        stopped = true;
        waiting.clear();
        return true;
    }

    /**
     * Moves time on, running each piece of work whose moment comes on the way, at its moment.
     *
     * @param elapsed how much time passes
     */
    void elapse(Duration elapsed) {
        Instant until = clock.instant().plus(elapsed);
        for (Optional<Scheduled> due = takeDueBy(until); due.isPresent(); due = takeDueBy(until)) {
            clock.set(due.get().at());
            due.get().work().run();
        }
        clock.set(until);
    }

    /** @return whether the scheduler has stopped this work */
    synchronized boolean stopped() {
        return stopped;
    }

    /** @return how many pieces of work are waiting for their moment */
    synchronized int waiting() {
        return waiting.size();
    }

    private Pending schedule(Duration delay, Duration period, Runnable work) {
        long id = ++issued;
        waiting.add(new Scheduled(id, clock.instant().plus(delay), period, work));
        return () -> cancel(id);
    }

    private synchronized void cancel(long id) {
        waiting.removeIf(scheduled -> scheduled.id() == id);
    }

    /** Takes the earliest work due by {@code until}, putting repeated work back at its next moment. */
    private synchronized Optional<Scheduled> takeDueBy(Instant until) {
        Optional<Scheduled> due = waiting.stream()
                                         .filter(scheduled -> !scheduled.at().isAfter(until))
                                         .min(Comparator.comparing(Scheduled::at));
        due.ifPresent(scheduled -> {
            waiting.remove(scheduled);
            if (scheduled.period() != null) {
                waiting.add(scheduled.next());
            }
        });
        return due;
    }
}
