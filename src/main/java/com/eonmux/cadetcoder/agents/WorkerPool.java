package com.eonmux.cadetcoder.agents;

import com.eonmux.cadetcoder.config.PerformanceConfig;
import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.timers.TimerScope;
import com.eonmux.cadetcoder.ui.OutputCapture;
import com.eonmux.cadetcoder.util.FailureReason;
import com.eonmux.cadetcoder.util.Ticker;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runs several workers over one shared briefing, each on a task of its own.
 *
 * <h2>Why the concurrency is small, and configurable</h2>
 *
 * <p>The binding constraint is not the machine, it is the provider. Every worker runs a full
 * agentic loop, so eight workers are eight concurrent streams of completions against one account
 * and one rate limit, and past a handful they spend more time waiting out each other's rate limits
 * than working. Three at a time keeps a run genuinely parallel while leaving the provider room to
 * answer; anyone who knows their own limits can raise it.</p>
 *
 * <h2>Why workers cannot spawn workers</h2>
 *
 * <p>{@code AgentCommand} guards against recursion with a thread-local depth, which a new thread
 * does not inherit — so without an explicit check here, a worker could start its own pool and each
 * of those another, multiplying without bound and with no single place to notice. The guard is a
 * flag on each worker's own thread: inside a worker, spawning is refused outright.</p>
 *
 * <p>Thread-safe: it holds settings it only reads, and each run's state is the run's own.</p>
 */
public final class WorkerPool {

    /** Workers allowed to run at once by default; the shipped value of {@code performance.threads}. */
    public static final int DEFAULT_CONCURRENCY = PerformanceConfig.DEFAULT_THREADS;

    /** Ceiling on the concurrency, however it is asked for; the most {@code performance.threads} takes. */
    public static final int MAX_CONCURRENCY = PerformanceConfig.MAX_THREADS;

    /** Most workers one call may start. */
    public static final int MAX_WORKERS = 8;

    /**
     * A one-run override of {@code performance.threads}, for a launcher script or a test.
     *
     * <p>The configuration is the setting a user is shown and told about; this is a way past it for
     * one process without writing to their file.</p>
     */
    public static final String CONCURRENCY_PROPERTY = "cadet.workers.concurrency";

    /**
     * Set while this thread IS a worker, so nested spawning can be refused.
     *
     * <p>Per-thread context, not shared state: each worker's thread sets it for itself while its
     * task runs and clears it before the pooled thread is reused.</p>
     */
    private static final ThreadLocal<Boolean> INSIDE_WORKER = ThreadLocal.withInitial(() -> false);

    /**
     * What one worker actually does.
     *
     * <p>A seam, not an extension point. The pool's job is scheduling, isolation and attribution;
     * without this it could only be exercised by starting real agents against a real provider, which
     * would make its behaviour untestable exactly where it matters — ordering, failure isolation, and
     * the nesting guard.</p>
     */
    @FunctionalInterface
    public interface WorkerRunner {
        /**
         * @param task     the worker's assignment
         * @param maxSteps per-worker step budget, or 0 for the agent's own default
         * @return the worker's exit code, 0 for success
         */
        int run(WorkerTask task, int maxSteps);
    }

    /** The performance settings, read whenever a run starts so a change applies to the next. */
    private final PerformanceConfig performance;

    /** Told when a worker's timer scope ends, so what the worker left behind is disposed of. */
    private final TimerScope.Ending               ending;

    /** What a run's and each worker's time is measured on. */
    private final Ticker                          ticker;

    /**
     * @param performance the performance settings, which set how many workers run at once
     * @param ending      told when a worker's timer scope ends, so the timers it set are forgotten
     *                    and the jobs it left running are handed to the session
     * @param ticker      what a run's and each worker's time is measured on
     */
    public WorkerPool(PerformanceConfig performance, TimerScope.Ending ending, Ticker ticker) {
        this.performance = Objects.requireNonNull(performance, "performance");
        this.ending      = Objects.requireNonNull(ending, "ending");
        this.ticker      = Objects.requireNonNull(ticker, "ticker");
    }

    /** @return whether the calling thread is itself a worker */
    public static boolean insideWorker() {
        return INSIDE_WORKER.get();
    }

    /** @return how many workers may run at once */
    public int concurrency() {
        String override = System.getProperty(CONCURRENCY_PROPERTY);
        if (override != null) {
            try {
                int value = Integer.parseInt(override.trim());
                if (value >= 1 && value <= MAX_CONCURRENCY) {
                    return value;
                }
            } catch (NumberFormatException ignored) {
                // fall through to what the user's configuration says
            }
        }
        return fromConfiguration(performance);
    }

    /**
     * What {@code performance.threads} and {@code performance.parallelProcessing} come to.
     *
     * <p>Switching parallel processing off means one at a time rather than none at all: the work
     * still has to happen, and a pool of zero would simply never run it. A thread count outside the
     * range is brought back into it rather than refused, because this is read on the way to
     * starting a run and the run is what the user asked for -- {@code config} is where an impossible
     * value is rejected, and it is, at the moment it is set.</p>
     *
     * @param performance the performance settings
     * @return a workable concurrency, never below 1 nor above {@link #MAX_CONCURRENCY}
     */
    private static int fromConfiguration(PerformanceConfig performance) {
        if (!performance.isParallelProcessing()) {
            return 1;
        }
        return Math.max(1, Math.min(MAX_CONCURRENCY, performance.getThreads()));
    }

    /**
     * Runs every task, returning once all of them have finished.
     *
     * <p>Results come back in task order regardless of the order they completed in, so a run reads
     * the same way twice and a worker's number always means the same worker.</p>
     *
     * @param tasks    what to run; at most {@link #MAX_WORKERS}
     * @param maxSteps per-worker step budget, or {@code 0} for the agent's own default
     * @param progress notified as each worker finishes, on the calling thread's behalf; may be null
     * @param runner   what each worker does; see {@link WorkerRunner}
     * @return one result per task, in the order the tasks were given
     */
    public List<WorkerResult> run(List<WorkerTask> tasks, int maxSteps,
                                         java.util.function.Consumer<WorkerResult> progress,
                                         WorkerRunner runner) {
        if (tasks == null || tasks.isEmpty()) {
            return List.of();
        }
        WorkerRun run = start(tasks, maxSteps, progress, runner);
        run.await(0);
        return run.results();
    }

    /**
     * Starts the workers and returns immediately.
     *
     * <p>The caller decides when — or whether — to wait. That is the difference between workers as
     * the next step and workers as something running alongside it, and it is the only way a run can
     * be asked about or stopped while it is still going.</p>
     *
     * @param tasks    what to run; at most {@link #MAX_WORKERS}
     * @param maxSteps per-worker step budget, or {@code 0} for the agent's own default
     * @param progress notified as each worker finishes; may be null
     * @param runner   what each worker does
     * @return a handle on the run
     */
    public WorkerRun start(List<WorkerTask> tasks, int maxSteps,
                                  java.util.function.Consumer<WorkerResult> progress,
                                  WorkerRunner runner) {
        requireStartable(tasks);
        ExecutorService pool = Executors.newFixedThreadPool(
                Math.min(concurrency(), tasks.size()) + 1, namedThreads());
        WorkerRun run = new WorkerRun(tasks, pool, ticker);

        run.bind(pool.submit(new WorkerCoordinator(run, pool, progress,
                                                   task -> worker(task, maxSteps, runner, run))));
        return run;
    }

    /**
     * A run that is already over, described by its results; see {@link WorkerRun#finished}.
     *
     * @param results what the workers produced, in any order
     * @return a finished run over those results, timed on this pool's ticker
     */
    public WorkerRun finished(List<WorkerResult> results) {
        return WorkerRun.finished(results, ticker);
    }

    /** Refuses a run that cannot be started: none, too many, or from inside a worker. */
    private static void requireStartable(List<WorkerTask> tasks) {
        if (tasks == null || tasks.isEmpty()) {
            throw new IllegalArgumentException("a run needs at least one task");
        }
        if (tasks.size() > MAX_WORKERS) {
            throw new IllegalArgumentException("at most " + MAX_WORKERS + " workers per run");
        }
        if (insideWorker()) {
            throw new IllegalStateException("a worker cannot start more workers");
        }
    }

    /**
     * How a failure is described in a worker's result, which the person reads: by its reason, never
     * by its Java class name; see {@link FailureReason}.
     *
     * @param failure what went wrong
     * @return its reason
     */
    static String describe(Throwable failure) {
        return FailureReason.of(failure);
    }

    /** One worker: its own agent, its own output, and nothing shared with its siblings but the briefing. */
    private Callable<WorkerResult> worker(WorkerTask task, int maxSteps, WorkerRunner runner,
                                          WorkerRun run) {
        return () -> runWorker(task, maxSteps, runner, run);
    }

    /**
     * Runs one worker on the calling pool thread and says how it ended.
     *
     * <p>A worker that throws is answered with a result, not an exception: this is the entry point
     * of the worker's thread, and one worker's failure must not end its siblings' run. The result
     * carries what the worker had already said, not an empty list. The lines are collected into the
     * run as they are produced, so they exist whether or not the worker got to the end -- and a
     * failure is the case where reading them matters most, since they are the only account of what
     * it was doing when it broke.</p>
     */
    private WorkerResult runWorker(WorkerTask task, int maxSteps, WorkerRunner runner,
                                   WorkerRun run) {
        long start = ticker.nanos();
        INSIDE_WORKER.set(true);
        try {
            int exit = runCollected(task, maxSteps, runner, run);
            return ended(task, exit, run.outputSoFar(task.index()),
                         ticker.since(start).toMillis());
        } catch (RuntimeException e) {
            DebugLogger.getInstance().error("WorkerPool", "Worker " + task.index() + " failed", e);
            return new WorkerResult(task, WorkerResult.Status.FAILED,
                                    run.outputSoFar(task.index()),
                                    ticker.since(start).toMillis(), describe(e));
        } finally {
            INSIDE_WORKER.remove();
        }
    }

    /**
     * Runs the worker's body with its output collected into the run and its own timer scope.
     *
     * <p>Collected into the run's own buffer rather than a private list, so the shell can show what
     * this worker is doing while it is still doing it. Its own timer scope, for the same reason it
     * gets its own output buffer: a check-in one worker sets itself is a note about the task only
     * that worker has, and delivered from a shared list it would arrive in whichever agent's prompt
     * was built next. The scope is given up when the task ends because these threads are pooled and
     * reused by the workers that follow.</p>
     *
     * @return the worker's exit code
     */
    private int runCollected(WorkerTask task, int maxSteps, WorkerRunner runner, WorkerRun run) {
        int[] exit = {1};
        OutputCapture.collectInto(run.transcriptFor(task.index())::add,
                () -> TimerScope.in(task.name(), ending,
                                    () -> exit[0] = runner.run(task, maxSteps)));
        return exit[0];
    }

    /** The result of a worker whose body returned, given its exit code. */
    private static WorkerResult ended(WorkerTask task, int exit, List<String> output, long elapsed) {
        if (Thread.currentThread().isInterrupted()) {
            return new WorkerResult(task, WorkerResult.Status.INTERRUPTED, output, elapsed,
                                    "stopped before finishing");
        }
        if (exit == 0) {
            return new WorkerResult(task, WorkerResult.Status.COMPLETED, output, elapsed, null);
        }
        return new WorkerResult(task, WorkerResult.Status.FAILED, output, elapsed,
                                "the agent reported exit code " + exit);
    }

    /** Named daemon threads, so a stuck worker is identifiable in a stack dump and never blocks exit. */
    private static ThreadFactory namedThreads() {
        AtomicInteger seq = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, "cadet-worker-" + seq.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }

}
