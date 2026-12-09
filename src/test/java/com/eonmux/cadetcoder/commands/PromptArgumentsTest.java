package com.eonmux.cadetcoder.commands;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** How a {@code prompt} invocation is read. */
class PromptArgumentsTest {

    @Test
    void noArgumentsListThePrompts() {
        PromptArguments parsed = PromptArguments.parse(new String[0]);

        assertThat(parsed.action()).isEqualTo("list");
        assertThat(parsed.promptName()).isEmpty();
        assertThat(parsed.content()).isNull();
        assertThat(parsed.contentFile()).isNull();
    }

    @Test
    void theNameMayFollowTheOptions() {
        PromptArguments parsed = PromptArguments.parse(new String[] {"edit", "-c", "text", "chat"});

        assertThat(parsed.action()).isEqualTo("edit");
        assertThat(parsed.promptName()).isEqualTo("chat");
        assertThat(parsed.content()).isEqualTo("text");
    }

    @Test
    void anOptionValueThatLooksLikeAFlagIsStillTheValue() {
        PromptArguments parsed = PromptArguments.parse(
                new String[] {"edit", "chat", "--content", "-not-a-flag", "--file", "--odd"});

        assertThat(parsed.content()).isEqualTo("-not-a-flag");
        assertThat(parsed.contentFile()).isEqualTo("--odd");
    }

    @Test
    void anUnknownFlagIsIgnoredRatherThanTakenAsTheName() {
        PromptArguments parsed = PromptArguments.parse(new String[] {"show", "--verbose", "chat"});

        assertThat(parsed.promptName()).isEqualTo("chat");
    }

    @Test
    void anOptionWithNoValueAndNullEntriesAreSkipped() {
        PromptArguments parsed = PromptArguments.parse(new String[] {null, "show", "chat", "-c"});

        assertThat(parsed.action()).isEqualTo("show");
        assertThat(parsed.promptName()).isEqualTo("chat");
        assertThat(parsed.content()).isNull();
    }
}
