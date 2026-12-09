package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.jobs.BackgroundJob;
import com.eonmux.cadetcoder.jobs.JobRegistry;
import com.eonmux.cadetcoder.timers.TimerInterval;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.ExitCode;
import com.eonmux.cadetcoder.util.Ticker;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;

/**
 * Waits for one job to end, or for all of them.
 *
 * <p>An agent with nothing to do until a build finishes would otherwise spend the wait on model
 * calls, asking what to do next and being told to wait. This spends it in one command instead.
 * The ending is NOT consumed here: it is announced where every other ending is announced, in
 * the next prompt, so waiting and being told are one thing that happens in order rather than
 * two that can disagree.</p>
 *
 * <h2>Why a job already reported is left out</h2>
 *
 * <p>A run often needs only some of its jobs before it can go on. It waits, is told the first
 * one has ended, and waits again on the same jobs for the rest. A job whose ending has already
 * been reported cannot end again, so it is not waited for. Counted, it would end every later wait
 * at once, and waiting for the rest would mean working out which ids to leave out.</p>
 *
 * <h2>Why a wait that names no job waits only for the caller's own</h2>
 *
 * <p>Several agents may have jobs running. A worker with nothing to do until its own build ends
 * would otherwise be woken by a build the session started, which it knows nothing about.</p>
 */
final class JobWait {

    /** How often a wait looks up from sleeping, so an interrupt is noticed promptly. */
    private static final long WAIT_TICK_MILLIS = 200;

    private final BooleanSupplier interrupted;
    private final JobRegistry     jobs;
    private final Ticker          ticker;

    /**
     * @param interrupted whether whoever started the wait has asked for it to stop
     * @param jobs        the session's jobs, among which the waited-for ones are found
     * @param ticker      what says when the wait has lasted as long as it was asked to
     */
    JobWait(BooleanSupplier interrupted, JobRegistry jobs, Ticker ticker) {
        this.interrupted = interrupted;
        this.jobs        = jobs;
        this.ticker      = ticker;
    }

    /** Whether a wait ends at the first job to end, or only once every one has. */
    enum Mode {
        FIRST(""),
        ALL("--all ");

        private final String flag;

        Mode(String flag) {
            this.flag = flag;
        }

        /** Whether enough of the jobs have ended for the wait to be over. */
        boolean isSatisfied(long ended, int waitedOn) {
            return this == ALL ? ended == waitedOn : ended > 0;
        }

        /** The option that asks for this mode again, with its trailing space. */
        String flag() {
            return flag;
        }
    }

    /**
     * What one {@code job wait} asked for.
     *
     * @param capSeconds how long to wait at most
     * @param mode       whether to wait for the first job or for all of them
     * @param ids        the jobs named, in order; empty for the caller's own running jobs
     * @param error      what is wrong with the arguments, or {@code null} when they could be read
     */
    record Request(long capSeconds, Mode mode, List<String> ids, String error) {

        Request {
            ids = Collections.unmodifiableList(new ArrayList<>(ids));
        }

        /**
         * Reads the arguments of one {@code job wait}.
         *
         * @param args the job ids, or nothing for the caller's own running jobs; {@code --all} to
         *             wait for every one of them; {@code -t <seconds>} to wait no longer than that
         * @return what was asked for, or a request whose {@link #error()} says why it cannot be read
         */
        static Request read(String[] args) {
            long         cap  = JobCommand.DEFAULT_WAIT_SECONDS;
            Mode         mode = Mode.FIRST;
            List<String> ids  = new ArrayList<>();
            for (int i = 0; i < args.length; i++) {
                String token = args[i];
                if ("--all".equals(token) || "-a".equals(token) || "all".equalsIgnoreCase(token)) {
                    mode = Mode.ALL;
                } else if ("--timeout".equals(token) || "-t".equals(token)) {
                    if (i + 1 >= args.length) {
                        return unreadable("Missing value for " + token + ".");
                    }
                    try {
                        cap = Math.min(JobCommand.MAX_WAIT_SECONDS,
                                       Math.max(0, Long.parseLong(args[++i].trim())));
                    } catch (NumberFormatException notANumber) {
                        return unreadable("Not a number of seconds: " + args[i]);
                    }
                } else {
                    ids.add(token);
                }
            }
            return new Request(cap, mode, ids, null);
        }

        private static Request unreadable(String error) {
            return new Request(0, Mode.FIRST, List.of(), error);
        }
    }

    /**
     * Waits as the arguments ask, and says how the jobs waited on stand.
     *
     * @param args the arguments of one {@code job wait}; see {@link Request#read}
     * @return the exit code
     */
    int waitFor(String[] args) {
        Request asked = Request.read(args);
        if (asked.error() != null) {
            OutputFormatter.printError(asked.error());
            return 1;
        }
        Optional<List<BackgroundJob>> named = asked.ids().isEmpty()
                                              ? Optional.of(ownRunning())
                                              : named(asked.ids());
        if (named.isEmpty()) {
            return 1;
        }
        List<BackgroundJob> waitingOn = notYetReported(named.get());
        if (waitingOn.isEmpty()) {
            return 0;
        }
        return awaitEnding(waitingOn, asked);
    }

    /**
     * The caller's own running jobs, having said so when there are none.
     *
     * @return the jobs, empty when there is nothing to wait for
     */
    private List<BackgroundJob> ownRunning() {
        List<BackgroundJob> running = jobs.runningHere();
        if (running.isEmpty()) {
            OutputFormatter.printInfo("None of your jobs is running, so there is nothing to wait for.");
        }
        return running;
    }

    /**
     * The jobs the ids name, each once, in the order first named.
     *
     * @param ids the ids as written
     * @return the jobs, or empty when an id names no job (an error has been printed)
     */
    private Optional<List<BackgroundJob>> named(List<String> ids) {
        List<BackgroundJob> named = new ArrayList<>();
        for (String id : ids) {
            Optional<BackgroundJob> found = jobs.find(id);
            if (found.isEmpty()) {
                OutputFormatter.printError("No job called " + id.trim()
                                           + ". `job list` shows them.");
                return Optional.empty();
            }
            if (!named.contains(found.get())) {
                named.add(found.get());
            }
        }
        return Optional.of(named);
    }

    /**
     * The jobs still worth waiting for, having said which were left out because their ending
     * has already been reported.
     */
    private List<BackgroundJob> notYetReported(List<BackgroundJob> named) {
        List<BackgroundJob> waitingOn = new ArrayList<>();
        List<String>        reported  = new ArrayList<>();
        for (BackgroundJob job : named) {
            if (job.isDone() && jobs.wasAnnounced(job)) {
                reported.add(job.id());
            } else {
                waitingOn.add(job);
            }
        }
        if (!reported.isEmpty()) {
            OutputFormatter.printInfo(String.join(", ", reported)
                    + (reported.size() == 1 ? " has" : " have")
                    + " already ended, and you were told in an earlier step; `job output <id>`"
                    + " shows what a job printed.");
        }
        return waitingOn;
    }

    /** Blocks until enough of the jobs have ended, the wait is taken back, or time runs out. */
    private int awaitEnding(List<BackgroundJob> waitingOn, Request asked) {
        long     started = ticker.nanos();
        Duration cap     = Duration.ofSeconds(asked.capSeconds());
        // Checked before the time: `-t 0` asks whether anything has ended, and a loop that tests
        // the deadline first answers "still running" without having looked.
        do {
            if (interrupted.getAsBoolean()) {
                OutputFormatter.printWarning("Stopped waiting.");
                return ExitCode.INTERRUPTED;
            }
            long ended = waitingOn.stream().filter(BackgroundJob::isDone).count();
            if (asked.mode().isSatisfied(ended, waitingOn.size())) {
                report(waitingOn, asked.mode());
                return 0;
            }
            if (ticker.since(started).compareTo(cap) >= 0) {
                break;
            }
            if (!pausedForATick()) {
                OutputFormatter.printWarning("Stopped waiting.");
                return ExitCode.INTERRUPTED;
            }
        } while (true);
        OutputFormatter.printInfo("Waited " + TimerInterval.render(Duration.ofSeconds(asked.capSeconds())) + ".");
        report(waitingOn, asked.mode());
        return 0;
    }

    /**
     * Sleeps for one tick of a wait.
     *
     * @return {@code false} when the sleep was interrupted, with the thread's interrupt flag put back
     */
    private static boolean pausedForATick() {
        try {
            Thread.sleep(WAIT_TICK_MILLIS);
            return true;
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * Says, for each job a wait was on, whether it has ended or how far it has got, and how to go
     * on waiting for the ones still running.
     *
     * @param jobs the jobs waited on, in the order they were named
     * @param mode whether the wait was for the first of them or every one
     */
    private static void report(List<BackgroundJob> jobs, Mode mode) {
        List<String> running = new ArrayList<>();
        for (BackgroundJob job : jobs) {
            if (job.isDone()) {
                OutputFormatter.printInfo(job.id() + " has finished (" + JobOutcome.of(job)
                                          + "); it is reported with the next step.");
            } else {
                OutputFormatter.printInfo(progress(job));
                running.add(job.id());
            }
        }
        if (!running.isEmpty()) {
            OutputFormatter.printInfo(
                    "To keep waiting for the rest: `job wait " + mode.flag()
                    + String.join(" ", running) + "`. Until then they keep running, and you are"
                    + " told when each one ends.");
        }
    }

    /**
     * How far a running job has got: how long it has run, how much it has printed, and the latest
     * line.
     *
     * <h2>Why a wait that runs out says this</h2>
     *
     * <p>A bare "still running", the same sentence every time, makes the second such wait, to the
     * guard that stops an agent repeating itself, the same command with the same result, and it is
     * refused as a loop; the agent cannot wait on its own job and goes to {@code ps} and
     * {@code jstack} to learn what this line tells it. The run time differs every time it is asked,
     * and the rest is what the agent is trying to find out.</p>
     *
     * <p>The latest line is read without moving the job's read position, so {@code job output}
     * still shows it as new. It is quoted whole: a line cut short could hide the part that
     * matters.</p>
     *
     * @param job a job that has not finished
     * @return one line about it
     */
    static String progress(BackgroundJob job) {
        String ran     = job.id() + " is still running after " + TimerInterval.render(job.runtime());
        long   printed = job.output().produced();
        if (printed == 0) {
            return ran + " and has printed nothing yet.";
        }
        List<String> latest = job.output().since(printed - 1, 1);
        String       line   = latest.isEmpty() ? "" : latest.get(0).strip();
        return ran + "; it has printed " + printed + (printed == 1 ? " line" : " lines")
               + ", the latest: " + line;
    }
}
