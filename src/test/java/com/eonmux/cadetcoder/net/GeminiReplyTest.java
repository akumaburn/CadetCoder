package com.eonmux.cadetcoder.net;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GeminiReplyTest {

    private static final ProviderExchange TARGET = ProviderExchange.to("google", "gemini-x", "https://gemini");

    private static Map<String, Object> reply(Object candidate) {
        return Map.of("candidates", List.of(candidate));
    }

    private static Map<String, Object> candidate(List<?> parts, String finishReason) {
        return Map.of("content", Map.of("parts", parts), "finishReason", finishReason);
    }

    @Test
    void theFirstCandidatesTextPartsAreJoined() {
        // Arrange
        Map<String, Object> result = reply(candidate(List.of(Map.of("text", "hello "), Map.of("text", "there")),
                                                     "STOP"));

        // Act / Assert
        assertThat(GeminiReply.textOf(result, TARGET)).isEqualTo("hello there");
    }

    @Test
    void aFunctionCallPartIsAnAnswer() {
        // Arrange
        Map<String, Object> result = reply(candidate(List.of(Map.of("functionCall", Map.of(
                "name", "read_file", "args", Map.of("path", "a.txt")))), "STOP"));

        // Act / Assert
        assertThat(GeminiReply.textOf(result, TARGET)).contains("read_file").contains("a.txt");
    }

    @Test
    void noCandidatesSaysSo() {
        assertThatThrownBy(() -> GeminiReply.textOf(Map.of("candidates", List.of()), TARGET))
                .isInstanceOf(LLMProtocolException.class)
                .hasMessageContaining("no completion candidates returned");
    }

    @Test
    void anOutputLimitReachedBeforeAnyTextIsNamed() {
        // Arrange: Gemini sends no content key at all for this turn.
        Map<String, Object> result = reply(Map.of("finishReason", "MAX_TOKENS"));

        // Act / Assert
        assertThatThrownBy(() -> GeminiReply.textOf(result, TARGET))
                .isInstanceOf(LLMProtocolException.class)
                .hasMessageContaining("finishReason: MAX_TOKENS");
    }

    @Test
    void aFilteredReplyIsNamedAsFiltered() {
        assertThatThrownBy(() -> GeminiReply.textOf(reply(Map.of("finishReason", "SAFETY")), TARGET))
                .hasMessageContaining("the provider filtered the reply (finishReason: SAFETY)");
    }

    @Test
    void aCandidateThatIsNotAnObjectIsTheBaseDetail() {
        assertThatThrownBy(() -> GeminiReply.textOf(reply("not a candidate"), TARGET))
                .isInstanceOf(LLMProtocolException.class)
                .hasMessageEndingWith("no content found in message.");
    }

    @Test
    void anyOtherReasonIsQuoted() {
        assertThatThrownBy(() -> GeminiReply.textOf(reply(candidate(List.of(), "RECITATION")), TARGET))
                .hasMessageContaining("no content found in message (finishReason: RECITATION)");
    }
}
