package com.eonmux.cadetcoder.commands;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Where the options of {@code bash} stop and the shell command it runs begins. */
class BashOptionsEndWhereTheCommandBeginsTest {

    @Test
    void readsEveryOwnOptionInFrontOfTheCommand() {
        BashCommand.Invocation asked = BashCommand.read(
                new String[] {"-t", "5000", "--description", "list it", "-f", "ls", "-la"});

        assertThat(asked.error()).isNull();
        assertThat(asked.timeoutMs()).isEqualTo(5000);
        assertThat(asked.description()).isEqualTo("list it");
        assertThat(asked.force()).isTrue();
        assertThat(asked.command()).isEqualTo("ls -la");
    }

    @Test
    void aDoubleDashEndsTheOptionsAndIsNotPartOfTheCommand() {
        BashCommand.Invocation asked = BashCommand.read(new String[] {"--", "-x", "--", "-f"});

        assertThat(asked.force()).isFalse();
        assertThat(asked.command()).isEqualTo("-x -- -f");
    }

    @Test
    void noArgumentsAtAllIsAnEmptyCommandWithTheDefaults() {
        BashCommand.Invocation asked = BashCommand.read(null);

        assertThat(asked.error()).isNull();
        assertThat(asked.command()).isEmpty();
        assertThat(asked.timeoutMs()).isEqualTo(120_000);
        assertThat(asked.description()).isNull();
    }

    @Test
    void aTimeoutWithNothingAfterItSaysWhichOptionLacksAValue() {
        assertThat(BashCommand.read(new String[] {"--timeout"}).error())
                .isEqualTo("Missing value for --timeout");
    }
}
