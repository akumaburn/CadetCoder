package com.eonmux.cadetcoder.net;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProviderJsonTest {

    private static final ProviderExchange TARGET = ProviderExchange.to("openai", "gpt-x", "https://api/v1");

    @Test
    void aRequestBodyIsWrittenInTheOrderItWasAssembled() {
        // Arrange
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("role", "user");
        message.put("content", "say \"hi\"");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", "gpt-x");
        body.put("temperature", 0.5);
        body.put("messages", List.of(message));

        // Act
        String json = ProviderJson.request(body);

        // Assert
        assertThat(json).isEqualTo(
                "{\"model\":\"gpt-x\",\"temperature\":0.5,"
                + "\"messages\":[{\"role\":\"user\",\"content\":\"say \\\"hi\\\"\"}]}");
    }

    @Test
    void aBodyJsonCannotCarryIsAProgrammingErrorNotAProviderFailure() {
        // Arrange
        Map<String, Object> body = Map.of("unserialisable", new Object());

        // Act / Assert
        assertThatThrownBy(() -> ProviderJson.request(body)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aReplyIsReadAsAnObject() {
        // Act
        Map<String, Object> reply = ProviderJson.reply("{\"choices\":[{\"index\":0}]}", TARGET,
                                                       ProviderJsonTest.class);

        // Assert
        assertThat(reply).containsKey("choices");
    }

    @Test
    void aReplyThatIsNotJsonIsAProtocolFailureThatKeepsWhatWentWrong() {
        // Act / Assert
        assertThatThrownBy(() -> ProviderJson.reply("<html>gateway</html>", TARGET, ProviderJsonTest.class))
                .isInstanceOfSatisfying(LLMProtocolException.class, failure -> {
                    assertThat(failure.getMessage()).contains("failed to parse response");
                    assertThat(failure.getCause()).isNotNull();
                    assertThat(failure.getProvider()).isEqualTo("openai");
                });
    }

    @Test
    void anEmptyOrNullReplyIsNamedAsSuch() {
        // Act / Assert
        assertThatThrownBy(() -> ProviderJson.reply("null", TARGET, ProviderJsonTest.class))
                .isInstanceOf(LLMProtocolException.class)
                .hasMessageContaining("the body is empty or JSON null");
        assertThatThrownBy(() -> ProviderJson.reply(null, TARGET, ProviderJsonTest.class))
                .isInstanceOf(LLMProtocolException.class)
                .hasMessageContaining("the body is empty or JSON null");
    }
}
