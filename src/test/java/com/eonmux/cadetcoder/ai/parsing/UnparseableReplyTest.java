package com.eonmux.cadetcoder.ai.parsing;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class UnparseableReplyTest {

    @Test
    void theReportNamesWhatEachStrategyThatCouldReadTheReplyExpected() {
        ParsedResponse report = UnparseableReply.report("text", new ParsingContext.Builder("hello").build(),
                                                        System.currentTimeMillis(),
                                                        List.of(new StubStrategy("Reader", true), new StubStrategy("Other", false)));

        assertThat(report.getResult()).isEqualTo(ParsedResponse.ParseResult.FORMAT_ERROR);
        assertThat(report.getErrors()).containsExactly(
            "All parsing strategies failed",
            "Unable to extract actionable content from AI response",
            "Reader: Failed to parse response using Reader strategy");
    }

    @Test
    void theSuggestionFollowsWhatTheRequestAsksFor() {
        ParsedResponse report = UnparseableReply.report("text", new ParsingContext.Builder("read the config").build(),
                                                        System.currentTimeMillis(), List.of());

        assertThat(report.getWarnings()).singleElement().asString()
            .startsWith("Suggestion: Try: {\"action\": \"read\"");
    }

    @Test
    void aRequestWithoutAKnownIntentGetsTheGeneralSuggestion() {
        ParsedResponse report = UnparseableReply.report("text", new ParsingContext.Builder("hm").build(),
                                                        System.currentTimeMillis(), List.of());

        assertThat(report.getWarnings()).singleElement().asString().startsWith("Suggestion: Use JSON format");
    }

    @Test
    void anUnexpectedFailureIsReportedByItsReasonAndNotItsType() {
        RuntimeException failure = new IllegalArgumentException("bad", new IllegalStateException("inner"));

        ParsedResponse report = UnparseableReply.failedUnexpectedly("text", System.currentTimeMillis(), failure);

        assertThat(report.getResult()).isEqualTo(ParsedResponse.ParseResult.FORMAT_ERROR);
        assertThat(report.getErrors()).first().isEqualTo("Parsing failed unexpectedly: bad");
    }

    @Test
    void aFailureWithoutAMessageIsAnInternalErrorAndNotItsType() {
        ParsedResponse report = UnparseableReply.failedUnexpectedly("text", System.currentTimeMillis(),
                                                                    new IllegalStateException());

        assertThat(report.getErrors()).first()
                .isEqualTo("Parsing failed unexpectedly: an internal error (the details go to the "
                           + "debug log when --debug is on)");
    }

    private record StubStrategy(String name, boolean handles) implements ParsingStrategy {

        @Override public ParsedResponse parse(String response, ParsingContext context) { return null; }
        @Override public String getStrategyName() { return name; }
        @Override public int getPriority() { return 1; }
        @Override public boolean canHandle(String response) { return handles; }
        @Override public double getExpectedConfidence() { return 0.5; }
    }
}
