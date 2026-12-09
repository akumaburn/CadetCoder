package com.eonmux.cadetcoder.net;

import com.eonmux.cadetcoder.ui.ThinkingView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChatCompletionReplyTest {

    private static final ProviderExchange TARGET = ProviderExchange.to("p", "m", "https://api/v1");

    /** A streamed answer files its reasoning for display on this thread; the next test starts clean. */
    @AfterEach
    void clearTheFiledReasoning() {
        ThinkingView.clear();
    }

    private static Map<String, Object> choice(Map<String, Object> message, String finishReason) {
        return Map.of("choices", List.of(Map.of("message", message, "finish_reason", finishReason)));
    }

    @Test
    void theFirstChoicesTextIsTheReply() {
        // Act
        String text = ChatCompletionReply.textOf(choice(Map.of("content", "hello"), "stop"), TARGET);

        // Assert
        assertThat(text).isEqualTo("hello");
    }

    @Test
    void aResponseWithNoChoicesSaysSo() {
        assertThatThrownBy(() -> ChatCompletionReply.textOf(Map.of("choices", List.of()), TARGET))
                .isInstanceOf(LLMProtocolException.class)
                .hasMessageContaining("no completion choices returned");
    }

    @Test
    void aChoiceWithNoTextSaysWhy() {
        assertThatThrownBy(() -> ChatCompletionReply.textOf(choice(Map.of("role", "assistant"), "content_filter"),
                                                            TARGET))
                .isInstanceOf(LLMProtocolException.class)
                .hasMessageContaining("the provider filtered the reply");
    }

    @Test
    void aWholePlainBodyIsHandedOnUnchanged() {
        // Arrange
        String body = "{\"choices\":[{\"message\":{\"content\":\"hi\"}}]}";

        // Act / Assert
        assertThat(ChatCompletionReply.intactBody(body, TARGET)).isSameAs(body);
    }

    @Test
    void aPlainBodyCutOffInFlightIsATransportFailure() {
        assertThatThrownBy(() -> ChatCompletionReply.intactBody("{\"choices\":[{\"mess", TARGET))
                .isInstanceOfSatisfying(LLMTransportException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(200));
    }

    @Test
    void aStreamedAnswerWinsOverItsReasoning() {
        // Act
        String text = ChatCompletionReply.streamed(CompletionStream.Result.streamed("answer", "thought"), TARGET);

        // Assert
        assertThat(text).isEqualTo("answer");
    }

    @Test
    void aStreamThatOnlyThoughtHandsBackTheThought() {
        // Act
        String text = ChatCompletionReply.streamed(CompletionStream.Result.streamed("", "thought"), TARGET);

        // Assert
        assertThat(text).isEqualTo("thought");
    }

    @Test
    void aStreamThatCarriedNothingSaysSo() {
        assertThatThrownBy(() -> ChatCompletionReply.streamed(CompletionStream.Result.streamed("", ""), TARGET))
                .isInstanceOf(LLMProtocolException.class)
                .hasMessageContaining("no completion content in stream");
    }
}
