package com.eonmux.cadetcoder.ai;

import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What each command that asks about code tells the model, and what any other command does.
 */
public class CommandPromptTest {

    @Test
    public void eachCommandWithAPromptOfItsOwnIsFoundByName() {
        assertThat(CommandPrompt.of("analyze")).isEqualTo(CommandPrompt.ANALYZE);
        assertThat(CommandPrompt.of("explain")).isEqualTo(CommandPrompt.EXPLAIN);
        assertThat(CommandPrompt.of("suggest")).isEqualTo(CommandPrompt.SUGGEST);
        assertThat(CommandPrompt.of("refactor")).isEqualTo(CommandPrompt.REFACTOR);
        assertThat(CommandPrompt.of("edit")).isEqualTo(CommandPrompt.EDIT);
    }

    @Test
    public void anyOtherCommandIsHelpedAsCodeOfNoParticularKind() {
        assertThat(CommandPrompt.of("temp")).isEqualTo(CommandPrompt.GENERAL);
        assertThat(CommandPrompt.of("")).isEqualTo(CommandPrompt.GENERAL);
        assertThat(CommandPrompt.of(null)).isEqualTo(CommandPrompt.GENERAL);
    }

    @Test
    public void anEditOpensAsATaskAndIsAnsweredWithCodeAlone() {
        CommandPrompt edit = CommandPrompt.of("edit");

        assertThat(edit.opening()).isEqualTo("task.");
        assertThat(edit.systemPrompt()).startsWith("You are a Java expert. Respond ONLY with code.\n");
    }

    @Test
    public void anAnalysisOpensByNamingWhatIsLookedAt() {
        assertThat(CommandPrompt.ANALYZE.opening())
                .isEqualTo("analysis. Please analyze the structure, quality, and potential issues.");
        assertThat(CommandPrompt.GENERAL.systemPrompt())
                .isEqualTo("You are an expert software engineer helping with code.");
    }
}
