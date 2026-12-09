package com.eonmux.cadetcoder.net;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class CompletionParametersTest {

    @Test
    void whatTheCallerGaveIsWhatIsAskedFor() {
        // Arrange
        Map<String, Object> given = Map.of(CompletionParameters.TEMPERATURE, 0.3,
                                           CompletionParameters.MAX_TOKENS, 2048,
                                           CompletionParameters.COMPLETION_TIMEOUT, 45);

        // Act
        CompletionParameters settings = CompletionParameters.read(given, 0.7f, 60);

        // Assert
        assertThat(settings.temperature()).isEqualTo(0.3f);
        assertThat(settings.maxTokens()).isEqualTo(2048);
        assertThat(settings.timeoutSeconds()).isEqualTo(45);
    }

    @Test
    void whatTheCallerLeftOutFallsBackToTheBackendsDefaultsAndNoCeiling() {
        // Act
        CompletionParameters settings = CompletionParameters.read(Map.of(), 0.2f, 300);

        // Assert
        assertThat(settings.temperature()).isEqualTo(0.2f);
        assertThat(settings.maxTokens()).isEqualTo(OutputBudget.UNLIMITED);
        assertThat(settings.timeoutSeconds()).isEqualTo(300);
    }

    @Test
    void noParametersAtAllIsReadAsNoneGiven() {
        // Act
        CompletionParameters settings = CompletionParameters.read(null, 0.7f, 30);

        // Assert
        assertThat(settings).isEqualTo(new CompletionParameters(0.7f, OutputBudget.UNLIMITED, 30));
    }

    @Test
    void anyNumberIsTakenAndAnythingElseIsIgnored() {
        // Arrange
        Map<String, Object> given = new HashMap<>();
        given.put(CompletionParameters.MAX_TOKENS, 4096L);
        given.put(CompletionParameters.COMPLETION_TIMEOUT, "90");
        given.put(CompletionParameters.TEMPERATURE, null);

        // Act
        CompletionParameters settings = CompletionParameters.read(given, 0.5f, 60);

        // Assert
        assertThat(settings.maxTokens()).isEqualTo(4096);
        assertThat(settings.timeoutSeconds()).isEqualTo(60);
        assertThat(settings.temperature()).isEqualTo(0.5f);
    }

    @Test
    void oneNumberIsReadWithItsOwnFallback() {
        assertThat(CompletionParameters.number(Map.of("k", 3), "k", 9)).isEqualTo(3);
        assertThat(CompletionParameters.number(Map.of(), "k", 9)).isEqualTo(9);
        assertThat(CompletionParameters.number(null, "k", 9)).isEqualTo(9);
    }
}
