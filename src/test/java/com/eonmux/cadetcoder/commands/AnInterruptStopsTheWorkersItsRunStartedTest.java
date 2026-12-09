package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.agents.WorkerPool;
import com.eonmux.cadetcoder.agents.WorkerRegistry;
import com.eonmux.cadetcoder.agents.WorkerRun;
import com.eonmux.cadetcoder.resume.ResumeBriefing;
import com.eonmux.cadetcoder.resume.ResumeScope;
import com.eonmux.cadetcoder.session.ResumePoint;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.Await;
import com.eonmux.cadetcoder.testing.TestClock;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.util.ExitCode;
import com.eonmux.cadetcoder.util.InterruptSignal;
import java.util.function.Supplier;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An interrupt stops the workers the interrupted run started, and {@code resume} runs again only
 * the tasks that did not finish.
 *
 * <p>The workers used to keep running after the command that started them was interrupted, with
 * nothing left to report what they did. A worker whose task finished keeps its result: running it
 * again would spend a model run on work that is already done.</p>
 */
public class AnInterruptStopsTheWorkersItsRunStartedTest {

    private static final long WAIT_SECONDS = 20;

    private final TestClock      clock    = TestClock.standing();
    private final TestServices   services = TestServices.at(clock);
    private final WorkerRegistry registry = services.background().workers();

    private TestOutputCapture output;

    @Before
    public void setUp() {
        output = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
        InterruptSignal.clear();
        registry.active().ifPresent(WorkerRun::cancel);
    }

    /**
     * Finishes "quick" at once, and holds any other task until it is stopped.
     *
     * <p>Each task opens a run of its own, as the agent a real worker runs does.</p>
     */
    private WorkerPool.WorkerRunner quickOrHeld() {
        return (task, maxSteps) -> {
            try (ResumeScope own = ResumeScope.open(services.session(), services.background())) {
                if (task.task().equals("quick")) {
                    return 0;
                }
                new CountDownLatch(1).await();
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
            return ExitCode.INTERRUPTED;
        };
    }

    private void awaitFinished(int count) {
        Await.until(count + " worker(s) to finish",
                    () -> registry.active().map(WorkerRun::finishedCount).orElse(0) >= count,
                    TimeUnit.SECONDS.toMillis(WAIT_SECONDS));
    }

    @Test
    public void anInterruptedWorkersRunStopsItsWorkersAndSavesWhichFinished() throws Exception {
        WorkersCommand workers = workers(quickOrHeld());
        CommandRegistry.InterruptionContext stop = new CommandRegistry.InterruptionContext();
        workers.setInterruptionContext(stop);
        int[] exit = new int[1];

        Thread running = new Thread(() -> exit[0] = workers.execute(
                new String[] {"quick", "held", "-b", "the shared briefing", "-m", "7"}));
        running.start();
        awaitFinished(1);
        WorkerRun run = registry.active().orElseThrow();
        stop.setInterrupted(true);
        running.interrupt();
        running.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));

        assertThat(exit[0]).isEqualTo(ExitCode.INTERRUPTED);
        assertThat(run.isCancelled()).as("the held worker was stopped").isTrue();

        ResumePoint point = services.session().getResumePoint().orElseThrow();
        assertThat(point.kind()).isEqualTo(ResumePoint.WORKERS);
        assertThat(point.interruptedAt()).as("stamped by the session's clock")
                                         .isEqualTo(clock.millis());
        // The held worker is saved as UNFINISHED, or as INTERRUPTED when its own ending was
        // recorded before the stop. Either way it is not finished, so a resume runs it again.
        assertThat(point.workers()).extracting(ResumePoint.Worker::task, ResumePoint.Worker::finished)
                                   .containsExactly(
                                           org.assertj.core.groups.Tuple.tuple("quick", true),
                                           org.assertj.core.groups.Tuple.tuple("held", false));
    }

    @Test
    public void aResumedWorkersRunRunsOnlyTheUnfinishedTasks() {
        services.session().setResumePoint(ResumePoint.workers(
                List.of("quick", "held", "-b", "the shared briefing", "-m", "7"),
                List.of(new ResumePoint.Worker(1, "quick", "COMPLETED", List.of("quick is done")),
                        new ResumePoint.Worker(2, "held", "UNFINISHED",
                                               List.of("read the retry code"))),
                clock));
        List<String> ran      = new CopyOnWriteArrayList<>();
        List<Integer> budgets = new CopyOnWriteArrayList<>();
        WorkerPool.WorkerRunner recording = (task, maxSteps) -> {
            ran.add(task.prompt());
            budgets.add(maxSteps);
            return 0;
        };

        int exit = resumingWorkersIn(() -> workers(recording))
                .execute(new String[0]);

        assertThat(exit).isEqualTo(ExitCode.OK);
        assertThat(ran).hasSize(1);
        assertThat(ran.get(0)).contains("held")
                              .contains("the shared briefing")
                              .contains("read the retry code")
                              .contains(ResumeBriefing.STOPPED_IS_NOT_REFUSED);
        assertThat(budgets).containsExactly(7);
        assertThat(output.getOutput()).contains("quick is done").contains("2 of 2 succeeded");
    }

    @Test
    public void aResumeRefusedWhileWorkersRunKeepsThePoint() throws Exception {
        assertThat(workers(quickOrHeld()).execute(new String[] {"start", "held"}))
                .isEqualTo(ExitCode.OK);
        services.session().setResumePoint(ResumePoint.workers(
                List.of("quick", "held"),
                List.of(new ResumePoint.Worker(1, "quick", "COMPLETED", List.of()),
                        new ResumePoint.Worker(2, "held", "UNFINISHED", List.of())),
                clock));

        int exit = resumingWorkersIn(() -> workers(quickOrHeld()))
                .execute(new String[0]);

        assertThat(exit).isEqualTo(1);
        assertThat(output.getAllOutput()).contains("already running");
        assertThat(services.session().getResumePoint())
                .as("the run can still be resumed once the other workers end")
                .isPresent();
    }

    @Test
    public void workersStartedInTheBackgroundAreStoppedWithTheRunThatStartedThem() throws Exception {
        WorkerRun run;
        try (ResumeScope scope = ResumeScope.open(services.session(), services.background())) {
            assertThat(workers(quickOrHeld()).execute(new String[] {"start", "quick", "held"}))
                    .isEqualTo(ExitCode.OK);
            awaitFinished(1);
            run = registry.active().orElseThrow();

            scope.stopped(ResumePoint.chat(List.of("review it"),
                    new ResumePoint.Chat("review it", List.of(), 0), clock));
        }

        assertThat(run.isCancelled()).isTrue();
        ResumePoint point = services.session().getResumePoint().orElseThrow();
        assertThat(point.workers()).extracting(ResumePoint.Worker::finished)
                                   .containsExactly(true, false);
    }

    /** A workers command whose workers run {@code runner}, as many at once as the shipped settings allow. */
    private WorkersCommand workers(WorkerPool.WorkerRunner runner) {
        return new WorkersCommand(runner, services.workerPool(), services.services().session(),
                                  services.background());
    }

    /** A resume whose workers run in {@code workers}; every other kind of run is the program's own. */
    private ResumeCommand resumingWorkersIn(Supplier<WorkersCommand> workers) {
        ResumableRuns standard = services.resumableRuns();
        return new ResumeCommand(new ResumableRuns(standard.chats(), standard.agents(),
                                                   standard.loops(), workers),
                                 services.services().session(), services.background(),
                                 services.clock());
    }
}
