package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.jobs.BackgroundJob;
import com.eonmux.cadetcoder.jobs.JobRegistry;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.Await;
import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.testing.TestClock;
import com.eonmux.cadetcoder.testing.TestServices;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Looking at a job that has not finished says how long it has run and what it last printed.
 *
 * <h2>The defect</h2>
 *
 * <p>An agent running an hour-long fit waited on it ten minutes at a time. Every wait that ran out
 * said the same sentence -- "Waited 10m; still running." -- so the second one was, to the guard
 * that stops an agent repeating itself, the same command with the same result, and it was refused
 * as a loop. The agent could not wait on its own job. It tried {@code sleep 420} (killed at the
 * two-minute shell limit), then {@code ps}, then {@code jstack}, to learn what one line from the
 * wait could have told it: how long the job had been going and whether it was still printing.</p>
 *
 * <p>{@code job output} with nothing new had the same sentence problem. Both now say how long the
 * job has run, which differs every time it is asked, and a wait says how much the job has printed
 * and its latest line.</p>
 */
class AjobStillRunningSaysHowFarItHasGotTest {

    private static final File HERE = new File(System.getProperty("user.dir"));

    private final ManualTicker      ticker   = ManualTicker.standing();
    private final TestServices      services = TestServices.at(TestClock.standing(), ticker);
    private final JobCommand        job      = services.command(JobCommand.class);
    private final JobRegistry       jobs     = services.background().jobs();
    private       TestOutputCapture output;

    @BeforeEach
    void startCapturing() {
        output = new TestOutputCapture();
        output.startCapture();
    }

    @AfterEach
    void stopCapturing() {
        output.stopCapture();
        jobs.stopAll();
    }

    /** Starts a job that prints two lines and then keeps running. */
    private BackgroundJob printingThenQuiet() throws Exception {
        BackgroundJob started =
                jobs.start("printf 'loading\\nfitting tau 0.7\\n'; sleep 30", null, HERE);
        Await.until("the job has printed both lines", () -> started.output().produced() >= 2);
        assertThat(started.output().produced()).isEqualTo(2);
        return started;
    }

    private String said(String... args) {
        int before = output.getOutput().length();
        assertThat(job.execute(args)).isZero();
        return output.getOutput().substring(before);
    }

    @Test
    void awaitThatRunsOutSaysHowLongTheJobHasRunAndWhatItLastPrinted() throws Exception {
        BackgroundJob started = printingThenQuiet();

        ticker.advance(Duration.ofMinutes(3));

        String said = said("wait", "-t", "0", started.id());

        assertThat(said)
                .contains(started.id())
                .contains("still running after 3m")
                .contains("2 lines")
                .contains("fitting tau 0.7");
    }

    @Test
    void twoWaitsThatRunOutDoNotSayTheSameThing() throws Exception {
        BackgroundJob started = printingThenQuiet();

        String first  = said("wait", "-t", "0", started.id());
        ticker.advance(Duration.ofSeconds(10));
        String second = said("wait", "-t", "0", started.id());

        assertThat(second)
                .as("a wait on a running job is not a repeat of the one before it")
                .isNotEqualTo(first);
    }

    @Test
    void ajobThatHasPrintedNothingYetIsSaidToHavePrintedNothing() throws Exception {
        BackgroundJob started = jobs.start("sleep 30", null, HERE);

        String said = said("wait", "-t", "0", started.id());

        assertThat(said).contains("still running").contains("printed nothing");
    }

    @Test
    void lookingAgainWithNothingNewSaysHowLongItHasRun() throws Exception {
        BackgroundJob started = printingThenQuiet();
        said("output", started.id());
        ticker.advance(Duration.ofSeconds(42));

        String said = said("output", started.id());

        assertThat(said).contains("Nothing new").contains("still running").contains("42s");
    }
}
