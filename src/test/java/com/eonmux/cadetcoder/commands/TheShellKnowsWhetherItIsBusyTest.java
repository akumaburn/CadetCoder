package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.agents.WorkerRegistry;
import com.eonmux.cadetcoder.ai.metrics.RequestMetricsRecorder;
import com.eonmux.cadetcoder.ui.Glyphs;
import com.eonmux.cadetcoder.util.InterruptSignal;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Whether a command is running, whether it has been asked to stop, and what the header says about
 * it -- the state a newly typed line is admitted against.
 */
public class TheShellKnowsWhetherItIsBusyTest {

    private final ShellTranscript transcript = new ShellTranscript(10, 100);
    private final ShellActivity   activity   =
            new ShellActivity(Glyphs.ASCII, transcript, new PromptHandshake(),
                              new ShellActivity.Pending(new RequestMetricsRecorder(ManualTicker.standing()),
                                                        new QueuedMessages(request -> { }),
                                                        new WorkerRegistry()));

    @AfterEach
    public void withdrawAnyInterrupt() {
        InterruptSignal.clear();
    }

    @Test
    public void anIdleShellIsNotBusyAndHasNothingToStop() {
        assertThat(activity.busy()).isEqualTo(new ShellActivity.Busy(false, false));
        assertThat(activity.requestInterrupt()).isFalse();
        assertThat(InterruptSignal.isRequested()).isFalse();
    }

    @Test
    public void aRunStartsBusyWithNothingAskedOfIt() {
        activity.begin("Running status");

        assertThat(activity.busy()).isEqualTo(new ShellActivity.Busy(true, false));
        assertThat(activity.spinnerFrame()).isZero();
    }

    @Test
    public void aStopIsAskedForButTheShellStaysBusyUntilTheRunEnds() {
        activity.begin("Running status");

        assertThat(activity.requestInterrupt()).isTrue();

        assertThat(activity.busy()).isEqualTo(new ShellActivity.Busy(true, true));
        assertThat(activity.isInterruptRequested()).isTrue();
        assertThat(InterruptSignal.isRequested()).isTrue();

        activity.end();

        assertThat(activity.isProcessing()).isFalse();
    }

    @Test
    public void aNewRunWithdrawsTheLastRunsInterrupt() {
        activity.begin("first");
        activity.requestInterrupt();
        activity.end();

        activity.begin("second");

        assertThat(activity.isInterruptRequested()).isFalse();
        assertThat(InterruptSignal.isRequested()).isFalse();
    }

    @Test
    public void theSpinnerTurnsOnlyWhileARunIsGoing() {
        assertThat(activity.tick()).isFalse();

        activity.begin("Running status");

        assertThat(activity.tick()).isTrue();
        assertThat(activity.spinnerFrame()).isEqualTo(1);
    }

    @Test
    public void theHeaderSaysWhatWasStartedUntilTheRunSaysMore() {
        activity.begin("Running status");

        String status = activity.liveStatus(80);

        assertThat(status).startsWith(Glyphs.ASCII.spinner(0));
        assertThat(status).contains("Running status");
    }

    @Test
    public void theRegionARunWritesIntoIsKept() {
        ShellTranscript.Segment opened =
                transcript.beginSegment(ShellTranscript.Kind.COMMAND, "status");

        activity.setSegment(opened);

        assertThat(activity.segment()).isSameAs(opened);
    }
}
