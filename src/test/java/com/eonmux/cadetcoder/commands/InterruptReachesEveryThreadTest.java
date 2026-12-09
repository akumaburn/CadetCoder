package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.Await;
import com.eonmux.cadetcoder.util.InterruptSignal;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An interrupt must reach the command wherever the command is running.
 *
 * <p>{@code CommandRegistry} decided whether the user had asked to stop by walking the CALLING
 * thread's stack for a frame whose class name contained {@code InteractiveShell}, and reading a
 * system property only if it found one. That is true of the shell's own command thread and of
 * nothing else. A sub-command dispatched by an agent runs on a {@code cadet-worker} thread whose
 * stack starts at {@code Thread.run}, so the check found no such frame, answered "not interrupted"
 * every time it was asked, and F2 did nothing -- for the part of a run that is most likely to be
 * long enough to need stopping.</p>
 */
public class InterruptReachesEveryThreadTest {

    /**
     * A command that keeps working until it is let go or something tells it to stop.
     *
     * <p>Reports {@code 0} when it is let go, which is what "nobody ever asked me to stop" looks
     * like from the outside.</p>
     */
    private static final class HeldCommand implements CommandRegistry.InterruptibleCommand {

        private final CountDownLatch started = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);

        @Override
        public int execute(String[] args) {
            started.countDown();
            try {
                release.await();
                return 0;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return 130;
            }
        }

        @Override
        public String getUsage() {
            return "held";
        }

        @Override
        public void setInterruptionContext(CommandRegistry.InterruptionContext context) {
        }
    }

    /** The lines sent while a command runs; a command run here is sent none. */
    private final QueuedMessages queued = new QueuedMessages(request -> { });

    private ExecutorService   workers;
    private Thread            workerThread;
    private TestOutputCapture output;

    @Before
    public void setUp() {
        // Named and shaped like the pool an agent's sub-commands actually run on: a plain thread
        // with no shell frame anywhere beneath it.
        workers = Executors.newSingleThreadExecutor(runnable -> {
            workerThread = new Thread(runnable, "cadet-worker-1");
            workerThread.setDaemon(true);
            return workerThread;
        });
        output = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
        workers.shutdownNow();
        InterruptSignal.clear();
    }

    private Future<Integer> startOnAWorkerThread(CommandRegistry.InterruptibleCommand command) {
        return workers.submit(() -> InterruptibleRun.execute(command, new String[0], queued));
    }

    /**
     * Lets the command finish once the run has been watched for a request to stop.
     *
     * <p>The watcher sleeps between looks, so a worker thread found sleeping has looked at least
     * once while the command was still going -- which is the moment a stale or misread request
     * would have stopped it.</p>
     */
    private int releasedOnceWatched(HeldCommand command, Future<Integer> run) throws Exception {
        assertThat(command.started.await(15, TimeUnit.SECONDS)).as("the command started").isTrue();
        Await.until("the run to be watched for a request to stop",
                    () -> workerThread.getState() == Thread.State.TIMED_WAITING);
        command.release.countDown();
        return run.get(15, TimeUnit.SECONDS);
    }

    @Test
    public void aCommandRunningFarFromTheShellStillStops() throws Exception {
        InterruptSignal.request();

        assertThat(startOnAWorkerThread(new HeldCommand()).get(15, TimeUnit.SECONDS))
                .as("the user asked for this to stop; it does not matter which thread it is on")
                .isEqualTo(130);
    }

    @Test
    public void aCommandNobodyInterruptedRunsToCompletion() throws Exception {
        HeldCommand command = new HeldCommand();

        assertThat(releasedOnceWatched(command, startOnAWorkerThread(command)))
                .as("nothing asked this to stop")
                .isEqualTo(0);
    }

    @Test
    public void aWithdrawnRequestDoesNotStopTheNextCommand() throws Exception {
        InterruptSignal.request();
        InterruptSignal.clear();
        HeldCommand command = new HeldCommand();

        assertThat(releasedOnceWatched(command, startOnAWorkerThread(command)))
                .as("the request was withdrawn before this command started")
                .isEqualTo(0);
    }

    /**
     * The stack is not where the answer lives.
     *
     * <p>Stated as a source rule because the defect is invisible from any single call site: the
     * check worked from the shell, which is where it was written and tried, and silently answered
     * "no" everywhere else.</p>
     */
    @Test
    public void nothingDecidesAnInterruptByLookingAtTheStack() throws java.io.IOException {
        java.util.List<String> offenders = new java.util.ArrayList<>();
        java.nio.file.Path     sources   = java.nio.file.Paths.get("src", "main", "java");

        try (java.util.stream.Stream<java.nio.file.Path> walk = java.nio.file.Files.walk(sources)) {
            for (java.nio.file.Path file
                    : (Iterable<java.nio.file.Path>) walk.filter(p -> p.toString().endsWith(".java"))::iterator) {
                String source = java.nio.file.Files.readString(file);
                if (source.contains("cadet.interrupt.requested")) {
                    offenders.add(file + " passes the interrupt through a system property");
                }
                String name = file.getFileName().toString();
                if ((name.equals("CommandRegistry.java") || name.equals("InterruptibleRun.java"))
                    && source.contains("getStackTrace()")) {
                    offenders.add(file + " decides something by sniffing the stack");
                }
            }
        }

        assertThat(offenders).isEmpty();
    }
}
