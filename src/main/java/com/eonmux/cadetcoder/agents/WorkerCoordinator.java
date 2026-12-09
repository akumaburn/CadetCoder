package com.eonmux.cadetcoder.agents;

import com.eonmux.cadetcoder.logging.DebugLogger;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * The one task that owns a worker run: it starts every worker, records each result as it arrives,
 * and ends the run however the run ends.
 *
 * <h2>Why one task owns the run</h2>
 *
 * <p>{@link WorkerPool#start} returns at once, so somebody other than its caller has to drain the
 * futures it never asked for. Everything this task does is inside one {@code try}, submission
 * included: a submission refused because a concurrent {@code workers stop} shut the pool down must
 * still reach the {@code finally}, or the run is never completed, anyone waiting on it waits for
 * ever, the status line keeps claiming workers are running, and the exception goes nowhere,
 * because nothing calls {@code get()} on this task's future.</p>
 *
 * <p>Not thread-safe, and not shared: it runs once, on one pool thread.</p>
 */
final class WorkerCoordinator implements Runnable {

    private final WorkerRun                                    run;
    private final ExecutorService                              pool;
    private final Consumer<WorkerResult>                       progress;
    private final Function<WorkerTask, Callable<WorkerResult>> workers;

    /** Each submitted worker's future, mapped to its task; its size is how many were submitted. */
    private final Map<Future<WorkerResult>, WorkerTask> whose = new IdentityHashMap<>();

    /**
     * @param run      the run being coordinated
     * @param pool     where the workers, and this task, run
     * @param progress told of each result as it is recorded; may be null
     * @param workers  the work one task becomes
     */
    WorkerCoordinator(WorkerRun run, ExecutorService pool, Consumer<WorkerResult> progress,
                      Function<WorkerTask, Callable<WorkerResult>> workers) {
        this.run      = run;
        this.pool     = pool;
        this.progress = progress;
        this.workers  = workers;
    }

    @Override
    public void run() {
        try {
            ExecutorCompletionService<WorkerResult> asTheyFinish =
                    new ExecutorCompletionService<>(pool);
            submitAll(asTheyFinish);
            recordAsTheyFinish(asTheyFinish);
        } catch (InterruptedException stopped) {
            // Waiting for the next worker to finish was interrupted, which is how this run is taken
            // back. The flag is re-raised and the run ends where it stands; whatever has already
            // been recorded stays recorded.
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            failedToStart(e);
        } catch (Error e) {
            // Recorded before it goes on: nothing calls get() on this task's future, so without the
            // log line and the results the failure would be seen nowhere.
            failedToStart(e);
            throw e;
        } finally {
            // complete() clears the activity counter; see WorkerRun#complete for why it lives
            // there and not here.
            run.complete();
            pool.shutdown();
        }
    }

    /**
     * Logs a failure of the coordinator itself and attributes it to the workers that never got to
     * run, so it is visible as a result rather than only as a count that does not add up.
     */
    private void failedToStart(Throwable cause) {
        DebugLogger.getInstance().error("WorkerCoordinator", "A worker run failed to start", cause);
        recordUnstarted(cause);
    }

    private void submitAll(ExecutorCompletionService<WorkerResult> asTheyFinish) {
        for (WorkerTask task : run.tasks()) {
            whose.put(asTheyFinish.submit(workers.apply(task)), task);
        }
    }

    /**
     * Records each result in the order the workers finish rather than the order they started.
     *
     * <p>Waited on by index, worker 2's result would not be recorded until worker 1 had been waited
     * for, however long ago 2 actually finished -- so the count the shell shows, the list of which
     * workers are still running, and the moment each progress callback fires would all describe the
     * slowest worker so far rather than what has happened. The results are sorted by worker number
     * when they are read back, so nothing downstream depends on the order they arrive in.</p>
     */
    private void recordAsTheyFinish(ExecutorCompletionService<WorkerResult> asTheyFinish)
            throws InterruptedException {
        for (int reported = 0; reported < whose.size(); reported++) {
            if (run.isCancelled()) {
                return;
            }
            Future<WorkerResult> next   = asTheyFinish.take();
            WorkerResult         result = await(next, whose.get(next));
            run.record(result);
            if (progress != null) {
                progress.accept(result);
            }
        }
    }

    /**
     * Gives every task that was never submitted a result saying why.
     *
     * <p>Only reachable when the coordinator itself fails -- a pool shut down mid-submission, or an
     * {@link Error} such as a pool thread that cannot be created, which is then rethrown. Without it those workers would simply be missing, and a run that reported "1 of
     * 4 finished" with no explanation for the other three is indistinguishable from one still
     * going.</p>
     */
    private void recordUnstarted(Throwable cause) {
        String           reason = "the run failed before this worker started: "
                                  + WorkerPool.describe(cause);
        List<WorkerTask> tasks  = run.tasks();
        for (int i = whose.size(); i < tasks.size(); i++) {
            run.record(new WorkerResult(tasks.get(i), WorkerResult.Status.FAILED, List.of(), 0,
                                        reason));
        }
    }

    /** Waits for one worker, turning any way it can fail into a result rather than an exception. */
    private static WorkerResult await(Future<WorkerResult> future, WorkerTask task) {
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            return new WorkerResult(task, WorkerResult.Status.INTERRUPTED, List.of(), 0,
                                    "stopped before finishing");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            return new WorkerResult(task, WorkerResult.Status.FAILED, List.of(), 0,
                                    WorkerPool.describe(cause));
        }
    }
}
