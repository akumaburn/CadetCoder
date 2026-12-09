package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.timers.AgentTimer;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/** How the arguments of {@code timer create} are read. */
class TimerRequestTest {

    @Test
    void readsTheIntervalTheLimitAndEveryOtherWordAsTheInstruction() {
        TimerRequest asked = TimerRequest.read(
                new String[] {"--every", "2m", "check", "the", "-l", "3", "build"});

        assertThat(asked.error()).isNull();
        assertThat(asked.every()).isEqualTo(Duration.ofMinutes(2));
        assertThat(asked.limit()).isEqualTo(3);
        assertThat(asked.instructionText()).isEqualTo("check the build");
    }

    @Test
    void leavesTheLimitUnlimitedAndTheIntervalAbsentWhenNeitherIsGiven() {
        TimerRequest asked = TimerRequest.read(new String[] {"look", "again"});

        assertThat(asked.every()).isNull();
        assertThat(asked.limit()).isEqualTo(AgentTimer.UNLIMITED);
        assertThat(asked.instruction()).containsExactly("look", "again");
    }

    @Test
    void holdsANegativeLimitAtZero() {
        assertThat(TimerRequest.read(new String[] {"-e", "1m", "--limit", "-4", "x"}).limit())
                .isZero();
    }

    @Test
    void saysWhichLimitIsNotANumber() {
        assertThat(TimerRequest.read(new String[] {"--limit", "many", "x"}).error())
                .isEqualTo("Not a number of firings: many");
    }

    @Test
    void reportsAnIntervalThatCannotBeReadWithTheParsersOwnReason() {
        TimerRequest asked = TimerRequest.read(new String[] {"--every", "soon", "x"});

        assertThat(asked.error()).isNotBlank();
        assertThat(asked.every()).isNull();
    }

    @Test
    void takesAnOptionWithNoValueAfterItForPartOfTheInstruction() {
        TimerRequest asked = TimerRequest.read(new String[] {"check", "--every"});

        assertThat(asked.every()).isNull();
        assertThat(asked.instructionText()).isEqualTo("check --every");
    }
}
