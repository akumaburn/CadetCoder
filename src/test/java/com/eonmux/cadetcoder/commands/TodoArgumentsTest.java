package com.eonmux.cadetcoder.commands;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** How a {@code todowrite} invocation is read. */
class TodoArgumentsTest {

    @Test
    void aNamedActionIsReadAndTheRestIsTheText() {
        TodoArguments parsed = TodoArguments.parse(new String[] {"add", "Write", "the", "report"});

        assertThat(parsed.action()).isEqualTo(TodoArguments.Action.ADD);
        assertThat(parsed.content()).isEqualTo("Write the report");
    }

    @Test
    void anUnknownFirstWordIsAnImplicitAddThatKeepsTheWord() {
        TodoArguments parsed = TodoArguments.parse(new String[] {"Write", "the", "report"});

        assertThat(parsed.action()).isEqualTo(TodoArguments.Action.ADD);
        assertThat(parsed.content()).isEqualTo("Write the report");
    }

    @Test
    void theActionIsReadInAnyCase() {
        assertThat(TodoArguments.parse(new String[] {"CLEAR"}).action())
                .isEqualTo(TodoArguments.Action.CLEAR);
    }

    @Test
    void statusAndPriorityAreLowerCasedAndPriorityDefaultsToMedium() {
        TodoArguments withBoth = TodoArguments.parse(
                new String[] {"add", "task", "--status", "IN_PROGRESS", "-p", "HIGH"});
        TodoArguments withNeither = TodoArguments.parse(new String[] {"add", "task"});

        assertThat(withBoth.status()).isEqualTo("in_progress");
        assertThat(withBoth.priority()).isEqualTo("high");
        assertThat(withNeither.status()).isNull();
        assertThat(withNeither.priority()).isEqualTo("medium");
    }

    @Test
    void inlineOptionValuesAreAccepted() {
        TodoArguments parsed = TodoArguments.parse(new String[] {"update", "-i=abc", "-s=completed"});

        assertThat(parsed.target()).isEqualTo("abc");
        assertThat(parsed.status()).isEqualTo("completed");
    }

    @Test
    void theTargetIsTheTextWhenNoIdIsGiven() {
        TodoArguments parsed = TodoArguments.parse(new String[] {"remove", "Write", "report"});

        assertThat(parsed.target()).isEqualTo("Write report");
    }

    @Test
    void anUnknownFlagIsReportedRatherThanTakenAsText() {
        TodoArguments parsed = TodoArguments.parse(new String[] {"add", "task", "--clear-completed"});

        assertThat(parsed.unknownOption()).contains("--clear-completed");
    }

    @Test
    void aValueTakingFlagWithNoValueIsAnUnknownOption() {
        TodoArguments parsed = TodoArguments.parse(new String[] {"update", "task", "-s"});

        assertThat(parsed.unknownOption()).contains("-s");
    }

    @Test
    void aLoneDashAndANegativeNumberAreText() {
        TodoArguments parsed = TodoArguments.parse(new String[] {"add", "-", "-5", "degrees"});

        assertThat(parsed.unknownOption()).isEmpty();
        assertThat(parsed.content()).isEqualTo("- -5 degrees");
    }
}
