package com.eonmux.cadetcoder.net;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ReplyAbsenceTest {

    @Test
    void anOutputLimitReachedWhileThinkingSaysTheThinkingSpentIt() {
        // Act
        String detail = ReplyAbsence.describe(Map.of("reasoning_content", "half a thought"), "length");

        // Assert
        assertThat(detail).startsWith(ChatCompletionContent.NO_CONTENT)
                          .contains("spent its whole output budget thinking")
                          .contains("ai.maxTokens");
    }

    @Test
    void anOutputLimitReachedWithoutThinkingSaysTheLimitCameFirst() {
        // Act
        String detail = ReplyAbsence.describe(Map.of(), "length");

        // Assert
        assertThat(detail).contains("reached its output limit before it wrote any");
    }

    @Test
    void aFilteredReplyIsNamedAsFiltered() {
        assertThat(ReplyAbsence.describe(Map.of(), "content_filter"))
                .isEqualTo(ChatCompletionContent.NO_CONTENT
                           + ": the provider filtered the reply (finish_reason: content_filter)");
    }

    @Test
    void aToolCallThatNamesNoToolIsNamedAsSuch() {
        // Arrange
        Map<String, Object> message = Map.of("tool_calls", List.of(Map.of("id", "1")));

        // Act / Assert
        assertThat(ReplyAbsence.describe(message, "tool_calls"))
                .isEqualTo(ChatCompletionContent.NO_CONTENT + ": the model answered with a tool call that names no tool");
    }

    @Test
    void anyOtherAbsenceListsWhatTheMessageDidCarryLeavingOutItsRole() {
        // Arrange
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("role", "assistant");
        message.put("content", null);
        message.put("refusal", null);

        // Act / Assert
        assertThat(ReplyAbsence.describe(message, "stop"))
                .isEqualTo(ChatCompletionContent.NO_CONTENT
                           + ": the message carried content, refusal and no text (finish_reason: stop)");
    }

    @Test
    void nothingAtAllIsTheBaseDetailAlone() {
        assertThat(ReplyAbsence.describe(Map.of(), null)).isEqualTo(ChatCompletionContent.NO_CONTENT);
        assertThat(ReplyAbsence.describe(Map.of("role", "assistant"), null))
                .isEqualTo(ChatCompletionContent.NO_CONTENT);
    }
}
