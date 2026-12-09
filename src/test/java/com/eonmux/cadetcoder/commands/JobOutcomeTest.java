package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.jobs.BackgroundJob;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The one word a job listing uses for how a job is doing. */
class JobOutcomeTest {

    private static BackgroundJob jobThatIs(BackgroundJob.State state, Integer exitCode) {
        BackgroundJob job = mock(BackgroundJob.class);
        when(job.state()).thenReturn(state);
        when(job.exitCode()).thenReturn(Optional.ofNullable(exitCode));
        return job;
    }

    @Test
    void aJobStillGoingIsRunning() {
        assertThat(JobOutcome.of(jobThatIs(BackgroundJob.State.RUNNING, null))).isEqualTo("running");
    }

    @Test
    void aJobThatWasEndedIsStopped() {
        assertThat(JobOutcome.of(jobThatIs(BackgroundJob.State.STOPPED, 143))).isEqualTo("stopped");
    }

    @Test
    void aJobThatEndedByItselfIsOkOrItsExitCode() {
        BackgroundJob.State ended = BackgroundJob.State.EXITED;

        assertThat(JobOutcome.of(jobThatIs(ended, 0))).isEqualTo("ok");
        assertThat(JobOutcome.of(jobThatIs(ended, 2))).isEqualTo("exit 2");
        assertThat(JobOutcome.of(jobThatIs(ended, null))).isEqualTo("exit -1");
    }
}
