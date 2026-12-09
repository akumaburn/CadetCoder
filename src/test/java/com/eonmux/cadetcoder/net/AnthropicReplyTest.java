package com.eonmux.cadetcoder.net;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AnthropicReplyTest {

    private static final ProviderExchange TARGET = ProviderExchange.to("anthropic", "claude-x", "https://api/v1");

    private static Map<String, Object> reply(Object content, String stopReason) {
        return stopReason == null ? Map.of("content", content)
                                  : Map.of("content", content, "stop_reason", stopReason);
    }

    @Test
    void textBlocksAreJoinedAndThinkingIsLeftOut() {
        // Arrange
        Map<String, Object> result = reply(List.of(
                Map.of("type", "thinking", "thinking", "pondering"),
                Map.of("type", "text", "text", "hello "),
                Map.of("type", "text", "text", "there")), "end_turn");

        // Act / Assert
        assertThat(AnthropicReply.textOf(result, TARGET)).isEqualTo("hello there");
    }

    @Test
    void aReplyOfThinkingAloneHandsBackTheThinking() {
        // Arrange
        Map<String, Object> result = reply(List.of(Map.of("type", "thinking", "thinking", "pondering")),
                                           "max_tokens");

        // Act / Assert
        assertThat(AnthropicReply.textOf(result, TARGET)).isEqualTo("pondering");
    }

    @Test
    void aToolUseBlockIsAnAnswer() {
        // Arrange
        Map<String, Object> result = reply(List.of(Map.of("type", "tool_use", "name", "read_file",
                                                          "input", Map.of("path", "a.txt"))), "tool_use");

        // Act / Assert
        assertThat(AnthropicReply.textOf(result, TARGET)).contains("read_file").contains("a.txt");
    }

    @Test
    void noBlocksAtAllSaysNoCompletionWasReturned() {
        assertThatThrownBy(() -> AnthropicReply.textOf(reply(List.of(), null), TARGET))
                .isInstanceOf(LLMProtocolException.class)
                .hasMessageContaining("no completion content returned");
        assertThatThrownBy(() -> AnthropicReply.textOf(Map.of(), TARGET))
                .isInstanceOf(LLMProtocolException.class)
                .hasMessageContaining("no completion content returned");
    }

    @Test
    void anOutputLimitReachedBeforeAnyTextIsNamed() {
        // Arrange
        Map<String, Object> result = reply(List.of(Map.of("type", "text", "text", "")), "max_tokens");

        // Act / Assert
        assertThatThrownBy(() -> AnthropicReply.textOf(result, TARGET))
                .isInstanceOf(LLMProtocolException.class)
                .hasMessageContaining("stop_reason: max_tokens")
                .hasMessageContaining("This API always receives a limit");
    }

    @Test
    void anyOtherAbsenceNamesTheBlocksThatCameAndWhyItStopped() {
        // Arrange
        Map<String, Object> result = reply(List.of(Map.of("type", "redacted_thinking", "data", "x")), "refusal");

        // Act / Assert
        assertThatThrownBy(() -> AnthropicReply.textOf(result, TARGET))
                .isInstanceOf(LLMProtocolException.class)
                .hasMessageContaining("no content found in message: the reply carried redacted_thinking blocks"
                                      + " and no text (stop_reason: refusal)");
    }
}
