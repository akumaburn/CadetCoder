package com.eonmux.cadetcoder.net;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConverseReplyTest {

    private static final ProviderExchange TARGET = ProviderExchange.to("amazon-bedrock", "m", "https://bedrock");

    private static Map<String, Object> reply(List<?> blocks, String stopReason) {
        Map<String, Object> output = Map.of("message", Map.of("role", "assistant", "content", blocks));
        return stopReason == null ? Map.of("output", output) : Map.of("output", output, "stopReason", stopReason);
    }

    @Test
    void theMessagesTextBlocksAreJoined() {
        // Arrange
        Map<String, Object> result = reply(List.of(Map.of("text", "hello "), Map.of("text", "there")), "end_turn");

        // Act / Assert
        assertThat(ConverseReply.textOf(result, TARGET)).isEqualTo("hello there");
    }

    @Test
    void aToolUseBlockIsAnAnswer() {
        // Arrange
        Map<String, Object> result = reply(List.of(Map.of("toolUse", Map.of(
                "name", "read_file", "input", Map.of("path", "a.txt")))), "tool_use");

        // Act / Assert
        assertThat(ConverseReply.textOf(result, TARGET)).contains("read_file").contains("a.txt");
    }

    @Test
    void anOutputLimitReachedBeforeAnyTextIsNamed() {
        assertThatThrownBy(() -> ConverseReply.textOf(reply(List.of(), "max_tokens"), TARGET))
                .isInstanceOf(LLMProtocolException.class)
                .hasMessageContaining("stopReason: max_tokens");
    }

    @Test
    void aFilteredReplyIsNamedAsFiltered() {
        assertThatThrownBy(() -> ConverseReply.textOf(reply(List.of(), "guardrail_intervened"), TARGET))
                .isInstanceOf(LLMProtocolException.class)
                .hasMessageContaining("the provider filtered the reply (stopReason: guardrail_intervened)");
    }

    @Test
    void aToolCallThatNamesNoToolIsNamedAsSuch() {
        assertThatThrownBy(() -> ConverseReply.textOf(reply(List.of(), "tool_use"), TARGET))
                .isInstanceOf(LLMProtocolException.class)
                .hasMessageContaining("stopped to call a tool but named none");
    }

    @Test
    void anyOtherReasonIsQuotedAndNoReasonIsTheBaseDetail() {
        assertThatThrownBy(() -> ConverseReply.textOf(reply(List.of(), "end_turn"), TARGET))
                .hasMessageContaining("no content found in message (stopReason: end_turn)");
        assertThatThrownBy(() -> ConverseReply.textOf(Map.of(), TARGET))
                .isInstanceOf(LLMProtocolException.class)
                .hasMessageEndingWith("no content found in message.");
    }
}
