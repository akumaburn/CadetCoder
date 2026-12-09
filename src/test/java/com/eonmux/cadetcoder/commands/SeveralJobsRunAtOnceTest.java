package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.CommandApproval;
import com.eonmux.cadetcoder.ai.RecentRequests;
import com.eonmux.cadetcoder.ai.SafetyCheck;
import com.eonmux.cadetcoder.jobs.BackgroundJob;
import com.eonmux.cadetcoder.jobs.JobNotice;
import com.eonmux.cadetcoder.jobs.JobRegistry;
import com.eonmux.cadetcoder.security.Safeguards;
import com.eonmux.cadetcoder.test.StubbedProvider;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.Await;
import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Several background jobs are started, tracked and waited on together.
 *
 * <h2>The defect</h2>
 *
 * <p>Up to {@link JobRegistry#MAX_RUNNING} jobs could run at once, but nothing the model was told
 * said so. A run with independent experiments to do started one, waited on it, read it, and only
 * then started the next: two fits that could have run side by side took the time of both. Each
 * start cost a step, and each step read a quarter of a million tokens; the model had to ask
 * {@code job list} to learn what was still running; and {@code job wait} could only wait for the
 * first of several jobs, so waiting for a set of them was one wait per job.</p>
 */
class SeveralJobsRunAtOnceTest {

    private static final File HERE = new File(System.getProperty("user.dir"));

    /** The safety check's model, which lets every command here run. */
    private final StubbedProvider model      = StubbedProvider.answering("ALLOW: it only sleeps.");
    private final TestServices    services   = TestServices.answeredBy(model);
    private final Safeguards      safeguards = services.services().safeguards();
    private final ManualTicker    ticker     = ManualTicker.standing();
    private final JobRegistry     jobs       = new JobRegistry(ticker);
    private TestOutputCapture     output;

    @BeforeEach
    void setUp() throws Exception {
        System.setProperty(CommandApproval.PROPERTY, "auto");
        output = new TestOutputCapture();
        output.startCapture();
    }

    @AfterEach
    void tearDown() {
        output.stopCapture();
        System.clearProperty(CommandApproval.PROPERTY);
        jobs.stopAll();
    }

    private JobCommand jobCommand() {
        return new JobCommand(safeguards, new SafetyCheck(
                services.completions(),
                new SafetyCheck.Evidence(safeguards.rules(), RecentRequests.NONE)), jobs, ticker);
    }

    private int run(String rawLine) {
        return jobCommand().execute(JobCommand.argvFor(rawLine, null).toArray(new String[0]));
    }

    @Test
    void oneActionWithAjobOnEachLineStartsThemAll() {
        int exit = run("start\n-d \"cap 60\" sleep 30\n-d \"cap 120\" sleep 30\n");

        assertThat(exit).isZero();
        assertThat(jobs.running()).extracting(BackgroundJob::description)
                                  .containsExactly("cap 60", "cap 120");
        assertThat(output.getAllOutput()).contains("j1").contains("j2");
    }

    @Test
    void everyCommandOfSuchAnActionIsScreened() {
        String[] argv = JobCommand.argvFor("start\n-d a sleep 1\nsleep 2", null).toArray(new String[0]);

        assertThat(JobCommand.startedCommands(argv)).containsExactly("sleep 1", "sleep 2");
    }

    @Test
    void acommandOnOneLineIsStillOneJob() {
        assertThat(run("start -d \"the suite\" sleep 30")).isZero();

        assertThat(jobs.running()).hasSize(1);
    }

    @Test
    void jobsBeyondTheLimitAreRefusedAndTheRestStillStart() {
        StringBuilder lines = new StringBuilder("start\n");
        for (int i = 0; i <= JobRegistry.MAX_RUNNING; i++) {
            lines.append("sleep 30\n");
        }

        int exit = run(lines.toString());

        assertThat(exit).isNotZero();
        assertThat(jobs.running()).hasSize(JobRegistry.MAX_RUNNING);
        assertThat(output.getAllOutput()).contains(JobRegistry.MAX_RUNNING + " background jobs");
    }

    @Test
    void waitingForAllReturnsOnlyWhenEveryOneHasEnded() throws Exception {
        BackgroundJob quick = jobs.start("sleep 0.2", null, HERE);
        BackgroundJob slow  = jobs.start("sleep 1.5", null, HERE);

        int exit = jobCommand().execute(new String[] {"wait", "--all", quick.id(), slow.id()});

        assertThat(exit).isZero();
        assertThat(quick.isDone()).isTrue();
        assertThat(slow.isDone()).isTrue();
    }

    @Test
    void waitingForAnyNamesWhatEndedAndWhatIsStillRunning() throws Exception {
        BackgroundJob quick = jobs.start("sleep 0.1", null, HERE);
        BackgroundJob slow  = jobs.start("sleep 30", null, HERE);
        quick.awaitEnd(Duration.ofSeconds(10));

        jobCommand().execute(new String[] {"wait", quick.id(), slow.id()});

        assertThat(output.getAllOutput())
                .contains(quick.id() + " has finished")
                .contains(slow.id() + " is still running");
    }

    @Test
    void everyPromptListsTheJobsStillRunning() throws Exception {
        jobs.start("sleep 30", "cap 60", HERE);
        jobs.start("sleep 30", "cap 120", HERE);

        String status = JobNotice.stillRunning(jobs);

        assertThat(status).contains("j1").contains("cap 60").contains("j2").contains("cap 120");
        assertThat(status).contains(String.valueOf(JobRegistry.MAX_RUNNING));
    }

    @Test
    void jobsAreListedInTheOrderTheyStarted() throws Exception {
        for (int i = 0; i < JobRegistry.MAX_RUNNING; i++) {
            jobs.start("sleep 30", null, HERE);
        }

        assertThat(jobs.all()).extracting(BackgroundJob::id)
                              .containsExactly("j1", "j2", "j3", "j4",
                                               "j5", "j6", "j7", "j8");
    }

    @Test
    void nothingIsListedWhenNothingIsRunning() {
        assertThat(JobNotice.stillRunning(jobs)).isEmpty();
    }

    @Test
    void theLatestLineOfAjobIsQuotedWhole() throws Exception {
        String        line = "x".repeat(500);
        BackgroundJob job  = jobs.start("echo " + line + "; sleep 30", null, HERE);
        Await.until("the job's line to be read", () -> job.output().produced() >= 1);

        assertThat(JobCommand.progress(job)).endsWith(line).doesNotContain("...");
    }
}
