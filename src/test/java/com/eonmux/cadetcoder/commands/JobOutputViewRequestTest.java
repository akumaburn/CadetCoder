package com.eonmux.cadetcoder.commands;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** How the arguments of {@code job output} are read. */
class JobOutputViewRequestTest {

    @Test
    void showsTwoHundredNewLinesOfTheNamedJobWhenNothingElseIsSaid() {
        JobOutputView.Request asked = JobOutputView.Request.read(new String[] {"j4"});

        assertThat(asked.error()).isNull();
        assertThat(asked.id()).isEqualTo("j4");
        assertThat(asked.lines()).isEqualTo(200);
        assertThat(asked.all()).isFalse();
    }

    @Test
    void takesTheFirstTokenThatIsNeitherAFlagNorItsValueForTheId() {
        JobOutputView.Request asked =
                JobOutputView.Request.read(new String[] {"-n", "20", "--all", "j2", "j3"});

        assertThat(asked.id()).isEqualTo("j2");
        assertThat(asked.lines()).isEqualTo(20);
        assertThat(asked.all()).isTrue();
    }

    @Test
    void leavesTheIdAbsentWhenNoneIsNamed() {
        assertThat(JobOutputView.Request.read(new String[] {"-a"}).id()).isNull();
    }

    @Test
    void saysWhatIsWrongWithALineCountThatCannotBeRead() {
        assertThat(JobOutputView.Request.read(new String[] {"j1", "--lines"}).error())
                .isEqualTo("Missing value for --lines.");
        assertThat(JobOutputView.Request.read(new String[] {"j1", "-n", "lots"}).error())
                .isEqualTo("Not a number of lines: lots");
    }
}
