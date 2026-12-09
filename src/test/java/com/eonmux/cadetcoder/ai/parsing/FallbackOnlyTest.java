package com.eonmux.cadetcoder.ai.parsing;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class FallbackOnlyTest {

    private static final ParsedResponse GUESS = new ParsedResponse.Builder(
            ParsedResponse.ParseResult.SUCCESS, ParsedResponse.ParsingStrategy.SEMANTIC_PARSING, "prose")
        .addAction(new ParsedAction.Builder("ls").build())
        .addWarning("guessed")
        .addMetadata("origin", "test")
        .setConfidence(0.6)
        .setProcessingTime(7)
        .build();

    @Test
    void aGuessBecomesAFormatErrorThatKeepsWhatWasGuessed() {
        ParsedResponse marked = FallbackOnly.marked(GUESS);

        assertThat(marked.getResult()).isEqualTo(ParsedResponse.ParseResult.FORMAT_ERROR);
        assertThat(marked.getStrategyUsed()).isEqualTo(ParsedResponse.ParsingStrategy.SEMANTIC_PARSING);
        assertThat(marked.getActions()).extracting(ParsedAction::getCommand).containsExactly("ls");
        assertThat(marked.getWarnings()).containsExactly("guessed");
        assertThat(marked.getMetadata()).containsEntry("origin", "test");
        assertThat(marked.getConfidence()).isEqualTo(0.6);
        assertThat(marked.getProcessingTimeMs()).isEqualTo(7);
        assertThat(ResponseParsingEngine.isFallbackOnly(marked)).isTrue();
    }

    @Test
    void theErrorsSayWhichFallbackMatched() {
        assertThat(FallbackOnly.marked(GUESS).getErrors()).containsExactly(
            "No structured action format (JSON / ACTION block / XML) found in the response",
            "Only the SEMANTIC_PARSING fallback matched, which infers actions from prose");
    }

    @Test
    void aGivenReasonIsReportedInstead() {
        assertThat(FallbackOnly.marked(GUESS, "too unsure").getErrors()).endsWith("too unsure");
    }
}
