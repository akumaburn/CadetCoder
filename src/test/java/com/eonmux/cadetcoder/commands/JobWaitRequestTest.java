package com.eonmux.cadetcoder.commands;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** How the arguments of {@code job wait} are read, and when a wait has waited long enough. */
class JobWaitRequestTest {

    @Test
    void waitsForTheFirstOfTheCallersOwnJobsForTheDefaultTimeWhenNothingIsSaid() {
        JobWait.Request asked = JobWait.Request.read(new String[0]);

        assertThat(asked.error()).isNull();
        assertThat(asked.capSeconds()).isEqualTo(JobCommand.DEFAULT_WAIT_SECONDS);
        assertThat(asked.mode()).isEqualTo(JobWait.Mode.FIRST);
        assertThat(asked.ids()).isEmpty();
    }

    @Test
    void readsIdsInOrderAndAllInAnyOfItsSpellings() {
        assertThat(JobWait.Request.read(new String[] {"j1", "all", "j2"}).ids())
                .containsExactly("j1", "j2");
        assertThat(JobWait.Request.read(new String[] {"-a", "j1"}).mode())
                .isEqualTo(JobWait.Mode.ALL);
        assertThat(JobWait.Request.read(new String[] {"j1", "--all"}).mode())
                .isEqualTo(JobWait.Mode.ALL);
    }

    @Test
    void holdsTheTimeoutBetweenZeroAndTheLongestWait() {
        assertThat(JobWait.Request.read(new String[] {"-t", "99999"}).capSeconds())
                .isEqualTo(JobCommand.MAX_WAIT_SECONDS);
        assertThat(JobWait.Request.read(new String[] {"--timeout", "-5"}).capSeconds()).isZero();
        assertThat(JobWait.Request.read(new String[] {"-t", " 30 "}).capSeconds()).isEqualTo(30);
    }

    @Test
    void saysWhatIsWrongWithATimeoutThatCannotBeRead() {
        assertThat(JobWait.Request.read(new String[] {"j1", "-t"}).error())
                .isEqualTo("Missing value for -t.");
        assertThat(JobWait.Request.read(new String[] {"--timeout", "soon"}).error())
                .isEqualTo("Not a number of seconds: soon");
    }

    @Test
    void aWaitForTheFirstEndsAtOneEndingAndAWaitForAllAtTheLast() {
        assertThat(JobWait.Mode.FIRST.isSatisfied(0, 3)).isFalse();
        assertThat(JobWait.Mode.FIRST.isSatisfied(1, 3)).isTrue();
        assertThat(JobWait.Mode.ALL.isSatisfied(2, 3)).isFalse();
        assertThat(JobWait.Mode.ALL.isSatisfied(3, 3)).isTrue();
    }

    @Test
    void theWayToWaitAgainRepeatsTheAllFlagOnlyForAWaitForAll() {
        assertThat(JobWait.Mode.FIRST.flag()).isEmpty();
        assertThat(JobWait.Mode.ALL.flag()).isEqualTo("--all ");
    }
}
