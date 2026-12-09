package com.eonmux.cadetcoder.jobs;

import com.eonmux.cadetcoder.timers.TimerNotice;
import com.eonmux.cadetcoder.timers.TimerRegistry;

import java.util.Objects;

/**
 * What a prompt is told about the work going on beside it: the timers that came due, the jobs that
 * ended, and the jobs still running, each in the calling thread's scope.
 *
 * <h2>Why withdrawing is not spending</h2>
 *
 * <p>{@link #dueNow()} withdraws the firings and the endings it reports, so the same one is never
 * reported twice; see {@link TimerRegistry#takeDue} and {@link JobRegistry#takeFinished}. Whoever
 * builds a prompt with them in it says afterwards whether the prompt was sent, with
 * {@link #delivered()} or {@link #undelivered()}. A prompt that is never sent would otherwise take
 * the reminder with it.</p>
 *
 * <p>Immutable; the registers it reads are thread-safe.</p>
 */
public final class BackgroundNotices {

    private final TimerRegistry timers;
    private final JobRegistry   jobs;

    /**
     * @param timers the session's timers
     * @param jobs   the session's jobs
     */
    public BackgroundNotices(TimerRegistry timers, JobRegistry jobs) {
        this.timers = Objects.requireNonNull(timers, "timers");
        this.jobs   = Objects.requireNonNull(jobs, "jobs");
    }

    /**
     * Every firing and every ending the calling scope is owed right now, rendered and withdrawn:
     * the timers first, then the jobs.
     *
     * @return the notices to append to the next prompt, or an empty string when nothing is due
     */
    public String dueNow() {
        return TimerNotice.render(timers.takeDue(), timers.zone())
               + JobNotice.render(jobs.takeFinished());
    }

    /**
     * The calling scope's jobs that are still going, rendered; read, not withdrawn.
     *
     * @return the list, or an empty string when none of this scope's jobs is running
     */
    public String stillRunning() {
        return JobNotice.stillRunning(jobs);
    }

    /** The prompt built with the last {@link #dueNow()} reached the model. */
    public void delivered() {
        timers.delivered();
        jobs.delivered();
    }

    /** The prompt built with the last {@link #dueNow()} was never sent, so it is owed again. */
    public void undelivered() {
        timers.returnUndelivered();
        jobs.returnUndelivered();
    }
}
