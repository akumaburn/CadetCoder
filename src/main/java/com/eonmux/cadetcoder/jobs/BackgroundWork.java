package com.eonmux.cadetcoder.jobs;

import com.eonmux.cadetcoder.agents.WorkerRegistry;
import com.eonmux.cadetcoder.timers.TimerRegistry;
import com.eonmux.cadetcoder.timers.TimerScope;

import java.util.Objects;

/**
 * What the session has going beside the conversation: the timers the model set itself, the jobs it
 * started, and the workers it ran.
 *
 * <p>The program builds one for the process, with one register of each, and hands it to what
 * starts, reads and stops that work: the commands, the loops that tell the model about it, the
 * shell that shows it, and the session that records it when a run stops. They are one holder
 * because they are asked about together -- what is running, what came due, what a resumed run has
 * to be told -- and because they end together when a worker's scope ends.</p>
 *
 * <p>Immutable as a holder; the registers are thread-safe.</p>
 *
 * @param timers  the timers, by scope
 * @param jobs    the background jobs
 * @param workers the most recent workers run
 */
public record BackgroundWork(TimerRegistry timers, JobRegistry jobs, WorkerRegistry workers) {

    /**
     * Refuses a missing register, which the first command to use it would otherwise fail on.
     *
     * @param timers  the timers
     * @param jobs    the background jobs
     * @param workers the most recent workers run
     */
    public BackgroundWork {
        Objects.requireNonNull(timers, "timers");
        Objects.requireNonNull(jobs, "jobs");
        Objects.requireNonNull(workers, "workers");
    }

    /**
     * Disposes of what a named scope leaves behind once it has ended: its timers are forgotten, and
     * its jobs, which still run, are handed to the session; see {@link TimerScope.Ending}.
     *
     * @param scope the scope that has ended
     */
    public void scopeEnded(String scope) {
        timers.forget(scope);
        jobs.scopeEnded(scope);
    }

    /** @return what a prompt is told about this work as it is built and sent */
    public BackgroundNotices notices() {
        return new BackgroundNotices(timers, jobs);
    }
}
