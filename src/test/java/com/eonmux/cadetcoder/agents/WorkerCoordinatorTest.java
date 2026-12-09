package com.eonmux.cadetcoder.agents;

import com.eonmux.cadetcoder.testing.ManualTicker;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The task that owns a worker run: every worker gets a result, and the run always ends.
 *
 * <p>Locks that a worker that throws is recorded as a failure with its reason, that each result
 * reaches the progress callback, that a run whose submissions are refused still records a result
 * for every worker, and that the run is completed and its pool shut down however it ends.</p>
 */
class WorkerCoordinatorTest {

    private static final List<WorkerTask> TASKS =
            List.of(new WorkerTask(1, "first", null), new WorkerTask(2, "second", null));

    @Test
    void everyWorkerIsRecordedAndReportedAsItFinishes() throws InterruptedException {
        ExecutorService    pool     = Executors.newFixedThreadPool(2);
        WorkerRun          run      = new WorkerRun(TASKS, pool, ManualTicker.standing());
        List<WorkerResult> reported = Collections.synchronizedList(new ArrayList<>());
        Function<WorkerTask, Callable<WorkerResult>> workers = task -> () -> {
            if (task.index() == 2) {
                throw new IllegalStateException("worker two broke");
            }
            return new WorkerResult(task, WorkerResult.Status.COMPLETED, List.of("done"), 5, null);
        };

        new WorkerCoordinator(run, pool, reported::add, workers).run();

        assertThat(run.isDone()).isTrue();
        assertThat(pool.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        assertThat(reported).hasSize(2);
        WorkerResult first  = run.resultFor(1).orElseThrow();
        WorkerResult second = run.resultFor(2).orElseThrow();
        assertThat(first.status()).isEqualTo(WorkerResult.Status.COMPLETED);
        assertThat(second.status()).isEqualTo(WorkerResult.Status.FAILED);
        assertThat(second.failure()).isEqualTo("worker two broke");
    }

    @Test
    void aRunWhoseWorkersCannotBeSubmittedStillGivesEachAResult() {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        pool.shutdown();
        WorkerRun run = new WorkerRun(TASKS, pool, ManualTicker.standing());

        new WorkerCoordinator(run, pool, null, task -> () -> {
            throw new AssertionError("never submitted");
        }).run();

        assertThat(run.isDone()).isTrue();
        assertThat(run.results()).hasSize(2).allSatisfy(result -> {
            assertThat(result.status()).isEqualTo(WorkerResult.Status.FAILED);
            assertThat(result.failure()).startsWith("the run failed before this worker started: ");
        });
    }

    /**
     * An {@link Error} while starting the workers -- a pool thread that cannot be created -- still
     * gives each unstarted worker a result saying why, and then goes on as the Error it is.
     */
    @Test
    void anErrorWhileStartingTheWorkersIsRecordedForThoseThatNeverRanAndRethrown() {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        WorkerRun       run  = new WorkerRun(TASKS, pool, ManualTicker.standing());
        Function<WorkerTask, Callable<WorkerResult>> workers = task -> {
            if (task.index() == 2) {
                throw new OutOfMemoryError("unable to create native thread");
            }
            return () -> new WorkerResult(task, WorkerResult.Status.COMPLETED, List.of(), 0, null);
        };
        WorkerCoordinator coordinator = new WorkerCoordinator(run, pool, null, workers);

        assertThatThrownBy(coordinator::run).isInstanceOf(OutOfMemoryError.class);

        assertThat(run.isDone()).isTrue();
        WorkerResult unstarted = run.resultFor(2).orElseThrow();
        assertThat(unstarted.status()).isEqualTo(WorkerResult.Status.FAILED);
        assertThat(unstarted.failure()).isEqualTo(
                "the run failed before this worker started: unable to create native thread");
    }
}
