package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.agents.WorkerRegistry;
import com.eonmux.cadetcoder.ai.PromptAttachments;
import com.eonmux.cadetcoder.ai.metrics.RequestMetricsRecorder;
import com.eonmux.cadetcoder.jobs.JobRegistry;
import com.eonmux.cadetcoder.session.SessionStore;
import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.ui.Glyphs;
import com.eonmux.cadetcoder.util.InterruptSignal;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * What Enter does with a typed line: an idle shell runs it on a thread of its own, a busy one
 * queues it behind the running command, and one whose command is still stopping refuses it. A stop
 * drops what was queued and says so.
 *
 * <p>Runs that actually start are awaited on a latch the stand-in command counts down, never on
 * the clock.</p>
 */
public class AlineIsRunQueuedOrRefusedTest {

    private static final long WAIT_SECONDS = 10;

    @TempDir
    Path dir;

    private final ShellTranscript     transcript = new ShellTranscript(20, 200);
    private final ShellRepaint        repaint    = new ShellRepaint();
    private final ShellFlash          flash      = new ShellFlash(repaint);
    private final ShellConsoleView    console    =
            new ShellConsoleView(new BackgroundPanes(new WorkerRegistry(), new JobRegistry(ManualTicker.standing())));
    private final PromptHandshake     prompt     = new PromptHandshake();
    private final QueuedMessages      queued     = new QueuedMessages(request -> { });
    private final ShellActivity       activity   =
            new ShellActivity(Glyphs.ASCII, transcript, prompt,
                              new ShellActivity.Pending(new RequestMetricsRecorder(ManualTicker.standing()),
                                                        queued,
                                                        new WorkerRegistry()));
    private final List<String>        ran        = new CopyOnWriteArrayList<>();
    private final CountDownLatch      started    = new CountDownLatch(1);
    private final CountDownLatch      finished   = new CountDownLatch(1);

    private ShellLineEditor editor;
    private ShellSubmission submission;

    @BeforeEach
    public void wireAnIdleShell() {
        editor = new ShellLineEditor(new CommandHistory(dir.resolve("history.log")),
                                     () -> Set.of("status"), prompt, repaint);
        ShellSelection selection = new ShellSelection(
                console, new ShellClipboard(mock(ShellTerminal.class), flash, Glyphs.ASCII),
                repaint);
        ShellScrollback scrollback =
                new ShellScrollback(transcript, mock(SessionStore.class), Glyphs.ASCII, repaint);
        submission = new ShellSubmission(
                new ShellSubmission.Wiring(editor, prompt, activity, scrollback,
                                           new ShellNavigation(console, selection, flash, repaint),
                                           () -> Set.of("status"), queued,
                                           new PromptAttachments()),
                (typed, command) -> {
                    ran.add(command);
                    started.countDown();
                },
                finished::countDown);
    }

    @AfterEach
    public void leaveNothingStopping() throws InterruptedException {
        finished.await(WAIT_SECONDS, TimeUnit.SECONDS);
        InterruptSignal.clear();
    }

    private String everything() {
        StringBuilder all = new StringBuilder();
        transcript.snapshot().forEach(s -> s.lines().forEach(l -> all.append(l).append('\n')));
        return all.toString();
    }

    @Test
    public void anIdleShellRunsTheLineAndKeepsItInTheHistory() throws InterruptedException {
        submission.submit("/status");

        assertThat(started.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
        assertThat(ran).containsExactly("/status");
        assertThat(everything()).contains("> /status");
        assertThat(editor.recentHistory()).containsExactly("1: /status");
    }

    @Test
    public void aBusyShellQueuesTheLineAndSaysSo() {
        activity.begin("Running something else");

        submission.submit("/status");

        assertThat(queued.size()).isEqualTo(1);
        assertThat(everything()).contains("*** Queued: /status ***");
        assertThat(ran).isEmpty();
        finished.countDown();
    }

    @Test
    public void aShellWhoseCommandIsStoppingRefusesTheLine() {
        activity.begin("Running something else");
        activity.requestInterrupt();

        submission.submit("/status");

        assertThat(queued.size()).isZero();
        assertThat(everything()).contains("The previous command is still stopping.");
        assertThat(editor.recentHistory()).isEmpty();
        finished.countDown();
    }

    @Test
    public void theNextQueuedLineStartsOnceTheShellIsFree() throws InterruptedException {
        queued.add(new QueuedMessages.Line("/status", "/status", "/status", null));

        assertThat(submission.startTheNextQueuedLine()).isTrue();

        assertThat(started.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
        assertThat(ran).containsExactly("/status");
    }

    @Test
    public void nothingQueuedStartsNothing() {
        assertThat(submission.startTheNextQueuedLine()).isFalse();
        finished.countDown();
    }

    @Test
    public void aBusyShellStartsNoQueuedLine() {
        activity.begin("Running something else");
        queued.add(new QueuedMessages.Line("/status", "/status", "/status", null));

        assertThat(submission.startTheNextQueuedLine()).isFalse();
        finished.countDown();
    }

    @Test
    public void anIdleShellHasNothingToStop() {
        assertThat(submission.requestInterrupt()).isFalse();
        finished.countDown();
    }

    @Test
    public void aStopDropsWhatWasQueuedAndSaysHowToGetItBack() {
        activity.begin("Running something else");
        submission.submit("/status");
        submission.submit("hello");

        assertThat(submission.requestInterrupt()).isTrue();

        assertThat(queued.size()).isZero();
        assertThat(everything()).contains("*** Command interruption requested ***",
                                          "2 queued lines were not sent. Press Up to recall them.");
        finished.countDown();
    }

    @Test
    public void aStopWithOneLineQueuedSpeaksOfIt() {
        activity.begin("Running something else");
        submission.submit("/status");

        submission.requestInterrupt();

        assertThat(everything()).contains("1 queued line was not sent. Press Up to recall it.");
        finished.countDown();
    }
}
