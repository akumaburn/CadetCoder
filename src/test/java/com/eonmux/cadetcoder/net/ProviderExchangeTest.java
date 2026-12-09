package com.eonmux.cadetcoder.net;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class ProviderExchangeTest {

    private static final ProviderExchange UNANSWERED = ProviderExchange.to("openai", "gpt-x", "https://api/v1");

    @Test
    void anExchangeNotYetAnsweredCarriesNoStatusExcerptOrHint() {
        // Act
        ProviderExchange exchange = ProviderExchange.to("openai", "gpt-x", "https://api/v1");

        // Assert
        assertThat(exchange.provider()).isEqualTo("openai");
        assertThat(exchange.model()).isEqualTo("gpt-x");
        assertThat(exchange.endpoint()).isEqualTo("https://api/v1");
        assertThat(exchange.statusCode()).isZero();
        assertThat(exchange.bodyExcerpt()).isNull();
        assertThat(exchange.retryAfter()).isNull();
    }

    @Test
    void anAnswerIsAddedToACopyAndTheOriginalIsLeftAlone() {
        // Act
        ProviderExchange answered = UNANSWERED.answered(503, "busy");

        // Assert
        assertThat(answered.statusCode()).isEqualTo(503);
        assertThat(answered.bodyExcerpt()).isEqualTo("busy");
        assertThat(answered.endpoint()).isEqualTo("https://api/v1");
        assertThat(UNANSWERED.statusCode()).isZero();
    }

    @Test
    void anotherAddressKeepsEverythingElse() {
        // Arrange
        ProviderExchange answered = UNANSWERED.answered(429, "slow down").withRetryAfter(Duration.ofSeconds(3));

        // Act
        ProviderExchange moved = answered.at("https://api/v1/chat/completions");

        // Assert
        assertThat(moved.endpoint()).isEqualTo("https://api/v1/chat/completions");
        assertThat(moved.statusCode()).isEqualTo(429);
        assertThat(moved.bodyExcerpt()).isEqualTo("slow down");
        assertThat(moved.retryAfter()).isEqualTo(Duration.ofSeconds(3));
        assertThat(moved.provider()).isEqualTo("openai");
    }

    @Test
    void aRetryHintIsCarriedWithoutDisturbingTheAnswer() {
        // Act
        ProviderExchange hinted = UNANSWERED.answered(429, "later").withRetryAfter(Duration.ofMillis(250));

        // Assert
        assertThat(hinted.retryAfter()).isEqualTo(Duration.ofMillis(250));
        assertThat(hinted.statusCode()).isEqualTo(429);
        assertThat(hinted.bodyExcerpt()).isEqualTo("later");
    }
}
