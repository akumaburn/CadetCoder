package com.eonmux.cadetcoder.commands;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SecretNamesTest {

    private static JsonNode tree(String json) throws Exception {
        return new ObjectMapper().readTree(json);
    }

    @Test
    void aKeyTokenOrPasswordNameIsASecret() {
        assertThat(SecretNames.isSecretName("ai.apiKey")).isTrue();
        assertThat(SecretNames.isSecretName("github.token")).isTrue();
        assertThat(SecretNames.isSecretName("db.password")).isTrue();
        assertThat(SecretNames.isSecretName("aws.secret_access")).isTrue();
    }

    @Test
    void aLimitThatMerelyMentionsTokensIsNotASecret() {
        assertThat(SecretNames.isSecretName("ai.maxTokens")).isFalse();
        assertThat(SecretNames.isSecretName("ai.model")).isFalse();
        assertThat(SecretNames.isSecretName(null)).isFalse();
    }

    @Test
    void aSecretValueIsMaskedAndAnOrdinaryOneIsNot() {
        assertThat(SecretNames.maskIfSecret("ai.apiKey", "sk-abcdefghijklmnop")).isEqualTo("sk-a...mnop");
        assertThat(SecretNames.maskIfSecret("ai.model", "gpt-4o")).isEqualTo("gpt-4o");
        assertThat(SecretNames.maskIfSecret("ai.apiKey", "")).isEmpty();
    }

    @Test
    void aSecretNamedFieldIsRedacted() throws Exception {
        JsonNode root = tree("{\"ai\":{\"apiKey\":\"sk-live\",\"model\":\"gpt-4o\"}}");

        SecretNames.redact(root);

        assertThat(root.at("/ai/apiKey").asText()).isEqualTo(SecretNames.REDACTED);
        assertThat(root.at("/ai/model").asText()).isEqualTo("gpt-4o");
    }

    @Test
    void everyValueBeneathASecretNamedContainerIsRedacted() throws Exception {
        JsonNode root = tree("{\"ai\":{\"providerApiKeys\":{\"anthropic\":\"sk-ant\",\"openai\":\"\"}}}");

        SecretNames.redact(root);

        assertThat(root.at("/ai/providerApiKeys/anthropic").asText()).isEqualTo(SecretNames.REDACTED);
        assertThat(root.at("/ai/providerApiKeys/openai").asText()).isEmpty();
    }

    @Test
    void objectsInsideArraysAreRedactedByTheirOwnNames() throws Exception {
        JsonNode root = tree("{\"servers\":[{\"name\":\"a\",\"token\":\"t-1\"}]}");

        SecretNames.redact(root);

        assertThat(root.at("/servers/0/token").asText()).isEqualTo(SecretNames.REDACTED);
        assertThat(root.at("/servers/0/name").asText()).isEqualTo("a");
    }
}
