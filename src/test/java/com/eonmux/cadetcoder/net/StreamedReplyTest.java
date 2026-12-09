package com.eonmux.cadetcoder.net;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StreamedReplyTest {

    private static final ProviderExchange TARGET = ProviderExchange.to("p", "m", "https://api/v1");

    private List<String>  told;
    private StreamedReply reply;

    @BeforeEach
    void setUp() {
        told  = new ArrayList<>();
        reply = new StreamedReply(TARGET, told::add);
    }

    @Test
    void contentAndReasoningAreAssembledInTheOrderTheyArrive() {
        // Act
        reply.accept("data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"think \"}}]}");
        reply.accept("data: {\"choices\":[{\"delta\":{\"reasoning\":\"more\"}}]}");
        reply.accept("data: {\"choices\":[{\"delta\":{\"content\":\"the \"}}]}");
        reply.accept("data: {\"choices\":[{\"delta\":{\"content\":\"answer\"}}]}");

        // Assert
        CompletionStream.Result result = reply.result();
        assertThat(result.content()).isEqualTo("the answer");
        assertThat(result.reasoning()).isEqualTo("think more");
        assertThat(result.eventStream()).isTrue();
        assertThat(told).containsExactly("think ", "more");
    }

    @Test
    void theEndOfTheStreamIsSaidByDone() {
        assertThat(reply.accept("data: [DONE]")).isTrue();
        assertThat(reply.accept("data: {\"choices\":[]}")).isFalse();
    }

    @Test
    void framingThatCarriesNothingIsPassedOver() {
        // Act
        boolean done = reply.accept("") || reply.accept(null) || reply.accept(": keep-alive")
                       || reply.accept("event: message") || reply.accept("id: 7")
                       || reply.accept("retry: 1000") || reply.accept("data:");

        // Assert
        assertThat(done).isFalse();
        assertThat(reply.result().content()).isEmpty();
    }

    @Test
    void aBareChunkFromASmallerServerIsReadAsOne() {
        // Act
        reply.accept("  {\"choices\":[{\"delta\":{\"content\":\"bare\"}}]}");

        // Assert
        assertThat(reply.result().content()).isEqualTo("bare");
    }

    @Test
    void noListenerIsNeededToCollectReasoning() {
        // Arrange
        StreamedReply unheard = new StreamedReply(TARGET, null);

        // Act
        unheard.accept("data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"quiet\"}}]}");

        // Assert
        assertThat(unheard.result().reasoning()).isEqualTo("quiet");
    }

    @Test
    void aLineThatIsNotThisProtocolIsNamed() {
        assertThatThrownBy(() -> reply.accept("<html>bad gateway</html>"))
                .isInstanceOf(LLMProtocolException.class)
                .hasMessageContaining("unrecognised line in stream: <html>bad gateway</html>");
    }

    @Test
    void aChunkCutOffInFlightIsATransportFailureAnotherAttemptCanHelp() {
        assertThatThrownBy(() -> reply.accept("data: {\"choices\":[{\"delta\":{\"content\":\"hal"))
                .isInstanceOfSatisfying(LLMTransportException.class,
                        failure -> assertThat(failure.getCause()).isNotNull());
    }

    @Test
    void aChunkThatWasNeverJsonIsAProtocolFailure() {
        assertThatThrownBy(() -> reply.accept("data: not json at all"))
                .isInstanceOf(LLMProtocolException.class)
                .hasMessageContaining("failed to parse response");
    }

    @Test
    void anErrorChunkIsReportedInTheProvidersWords() {
        assertThatThrownBy(() -> reply.accept("data: {\"error\":{\"message\":\"quota exceeded for model\"}}"))
                .isInstanceOf(LLMProtocolException.class)
                .hasMessageContaining("quota exceeded for model");
    }
}
