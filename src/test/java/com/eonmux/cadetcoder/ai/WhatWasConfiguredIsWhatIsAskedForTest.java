package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.ai.metrics.ReportedUsage;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The settings that say how to ask a model reach the model.
 *
 * <p><b>The defect</b>: {@code ai.temperature}, {@code ai.maxTokens} and
 * {@code ai.completionTimeoutSeconds} were offered by {@code /config}, saved, listed and documented.
 * Almost every caller hands the model an empty parameter map, and every backend answers an empty map
 * with a literal of its own, so on the path every configured provider takes all three settings were
 * read by nothing. Setting one reported success and changed what was sent not at all.</p>
 */
class WhatWasConfiguredIsWhatIsAskedForTest {

    private final TestServices services = TestServices.create();

    @BeforeEach
    void setUp() {
        System.setProperty(CompletionService.RETRY_BACKOFF_PROPERTY, "0");
        ReportedUsage.clear();
    }

    @AfterEach
    void tearDown() {
        System.clearProperty(CompletionService.RETRY_BACKOFF_PROPERTY);
        ReportedUsage.clear();
    }

    /** A configuration that asks for values nothing would arrive at by accident. */
    private void configuredWith(float temperature, int maxTokens, int timeoutSeconds) {
        AiConfig ai = services.settings().getAi();
        ai.setTemperature(temperature);
        ai.setMaxTokens(maxTokens);
        ai.setCompletionTimeoutSeconds(timeoutSeconds);
    }

    private static AIClient answering() throws Exception {
        AIClient client = mock(AIClient.class);
        when(client.getModelName()).thenReturn("a-model");
        when(client.complete(any(PromptData.class), anyMap())).thenReturn("it answered");
        return client;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> whatWasAskedOf(AIClient client) throws Exception {
        ArgumentCaptor<Map<String, Object>> asked = ArgumentCaptor.forClass(Map.class);
        verify(client).complete(any(PromptData.class), asked.capture());
        return asked.getValue();
    }

    @Test
    void theConfiguredValuesAreTheOnesSent() throws Exception {
        configuredWith(0.25f, 1234, 42);
        AIClient client = answering();

        services.completions().completeMeasured(client, new PromptData("system", "user"),
                                                new HashMap<>());

        Map<String, Object> asked = whatWasAskedOf(client);
        assertThat(((Number) asked.get(RequestSettings.TEMPERATURE)).floatValue()).isEqualTo(0.25f);
        assertThat(((Number) asked.get(RequestSettings.MAX_TOKENS)).intValue()).isEqualTo(1234);
        assertThat(((Number) asked.get(RequestSettings.COMPLETION_TIMEOUT)).intValue()).isEqualTo(42);
    }

    @Test
    void whatTheCallerAsksForStandsOverWhatWasConfigured() throws Exception {
        configuredWith(0.25f, 1234, 42);
        AIClient client = answering();

        Map<String, Object> mine = new HashMap<>();
        mine.put(RequestSettings.TEMPERATURE, 0.1);

        services.completions().completeMeasured(client, new PromptData("system", "user"), mine);

        Map<String, Object> asked = whatWasAskedOf(client);
        assertThat(((Number) asked.get(RequestSettings.TEMPERATURE)).doubleValue()).isEqualTo(0.1);
        assertThat(((Number) asked.get(RequestSettings.MAX_TOKENS)).intValue())
                .as("the one thing the caller cared about is not the whole request")
                .isEqualTo(1234);
        assertThat(mine)
                .as("the caller's map is the caller's; one request's settings must not become the next's")
                .containsOnlyKeys(RequestSettings.TEMPERATURE);
    }
}
