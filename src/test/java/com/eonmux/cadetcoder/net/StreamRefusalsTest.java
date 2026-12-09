package com.eonmux.cadetcoder.net;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class StreamRefusalsTest {

    private final StreamRefusals refusals = new StreamRefusals();

    @AfterEach
    void tearDown() {
        System.clearProperty(OpenAICompatibleBackend.STREAMING_PROPERTY);
    }

    private static LLMBadRequestException rejection(String provider, String said) {
        return new LLMBadRequestException(said, ProviderExchange.to(provider, "m", "https://x").answered(400, said));
    }

    @Test
    void aStreamIsAskedForUntilSomethingSaysOtherwise() {
        assertThat(refusals.mayAsk("acme", "m")).isTrue();
    }

    @Test
    void streamingTurnedOffForTheRunIsNotAskedFor() {
        // Arrange
        System.setProperty(OpenAICompatibleBackend.STREAMING_PROPERTY, " FALSE ");

        // Act / Assert
        assertThat(refusals.mayAsk("acme", "m")).isFalse();
    }

    @Test
    void aRejectionOfAnUnmarkedRequestIsRememberedAsARefusalToStream() {
        // Arrange
        String provider = "acme";

        // Act
        refusals.noteRejection(provider, "m", InlineCacheMarker.NONE, rejection(provider, "bad request"));

        // Assert
        assertThat(refusals.mayAsk(provider, "m")).isFalse();
        assertThat(refusals.mayAsk(provider, "another-model")).isTrue();
    }

    @Test
    void aRejectionOfAMarkedRequestIsRememberedOnlyWhenItNamesTheStream() {
        // Arrange
        String marker = "refuses-markers";
        String stream = "refuses-streams";

        // Act
        refusals.noteRejection(marker, "m", InlineCacheMarker.CACHE_CONTROL,
                               rejection(marker, "cache_control is not allowed here"));
        refusals.noteRejection(stream, "m", InlineCacheMarker.CACHE_CONTROL,
                               rejection(stream, "stream is not supported for this model"));

        // Assert
        assertThat(refusals.mayAsk(marker, "m")).isTrue();
        assertThat(refusals.mayAsk(stream, "m")).isFalse();
    }

    /**
     * Refusals are remembered for a bounded number of models. Asking about a refusal counts as
     * using it, so a model still being asked keeps its refusal over one nobody asks about.
     */
    @Test
    void pastTheMostRememberedTheRefusalLeastRecentlyAskedAboutIsForgotten() {
        // Arrange
        refuse("acme");
        for (int other = 1; other < StreamRefusals.MOST_REMEMBERED; other++) {
            refuse("other-" + other);
        }
        assertThat(refusals.mayAsk("acme", "m")).isFalse();

        // Act
        refuse("other-" + StreamRefusals.MOST_REMEMBERED);

        // Assert
        assertThat(refusals.mayAsk("other-1", "m")).isTrue();
        assertThat(refusals.mayAsk("acme", "m")).isFalse();
    }

    private void refuse(String provider) {
        refusals.noteRejection(provider, "m", InlineCacheMarker.NONE, rejection(provider, "bad"));
    }

    @Test
    void wordingThatNamesTheStreamAsTheProblemIsRecognised() {
        assertThat(StreamRefusals.looksLikeStreamRejection("Unknown parameter: stream_options")).isTrue();
        assertThat(StreamRefusals.looksLikeStreamRejection("streaming is unsupported")).isTrue();
        assertThat(StreamRefusals.looksLikeStreamRejection("Invalid value for 'stream'")).isTrue();
        assertThat(StreamRefusals.looksLikeStreamRejection("unrecognised field stream")).isTrue();
        assertThat(StreamRefusals.looksLikeStreamRejection("the prompt is too long")).isFalse();
        assertThat(StreamRefusals.looksLikeStreamRejection("upstream timeout")).isFalse();
        assertThat(StreamRefusals.looksLikeStreamRejection(null)).isFalse();
    }
}
