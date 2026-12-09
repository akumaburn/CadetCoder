package com.eonmux.cadetcoder.net;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

class RetryNoticeTest {

    private static final RetryPolicy THREE_ATTEMPTS = new RetryPolicy(3, 1L, 10L, new Random(7));
    private static final ProviderExchange TARGET  = ProviderExchange.to("openai", "gpt-x", "https://api/v1");

    @Test
    void aRateLimitIsNamedWithItsStatusAndTheAttemptComing() {
        // Arrange
        LLMException limited = new LLMRateLimitException(TARGET.answered(429, null));

        // Act
        String notice = RetryNotice.text(limited, 1, THREE_ATTEMPTS, 1_500);

        // Assert
        assertThat(notice).isEqualTo("Rate limited by provider 'openai' (HTTP 429); retrying (attempt 2/3) in 1s");
    }

    @Test
    void aServerErrorNamesTheStatusItAnsweredWith() {
        // Arrange
        LLMException failing = new LLMServerException(TARGET.answered(502, null));

        // Act
        String notice = RetryNotice.text(failing, 2, THREE_ATTEMPTS, 250);

        // Assert
        assertThat(notice).isEqualTo("Provider 'openai' returned HTTP 502; retrying (attempt 3/3) in 250ms");
    }

    @Test
    void anUnreachableProviderIsNotCalledATimeout() {
        // Arrange
        LLMException unreachable = new LLMTransportException("openai", "gpt-x", "https://api/v1",
                                                             new IOException("refused"));

        // Act
        String notice = RetryNotice.text(unreachable, 1, THREE_ATTEMPTS, 90_000);

        // Assert
        assertThat(notice).startsWith("Cannot reach provider 'openai'").endsWith("in 1m 30s");
    }

    @Test
    void aTimeoutAndAnIncompleteAnswerAreToldApart() {
        // Arrange
        LLMException timedOut   = LLMTransportException.timedOut(TARGET.answered(408, null));
        LLMException incomplete = LLMTransportException.incompleteResponse("openai", "gpt-x", "https://api/v1",
                                                                           "cut off");

        // Act
        String timedOutNotice   = RetryNotice.text(timedOut, 1, THREE_ATTEMPTS, 10);
        String incompleteNotice = RetryNotice.text(incomplete, 1, THREE_ATTEMPTS, 10);

        // Assert
        assertThat(timedOutNotice).startsWith("Request to provider 'openai' timed out (HTTP 408)");
        assertThat(incompleteNotice).startsWith("Provider 'openai' returned an incomplete response");
    }

    @Test
    void anUnlimitedPolicyCountsWithoutACeiling() {
        // Arrange
        RetryPolicy  unlimited = new RetryPolicy(RetryPolicy.UNLIMITED, 1L, 10L, new Random(7));
        LLMException failing   = new LLMServerException(TARGET.answered(503, null));

        // Act
        String notice = RetryNotice.text(failing, 4, unlimited, 2_000);

        // Assert
        assertThat(notice).startsWith("Provider 'openai' returned HTTP 503; retrying (attempt 5) in 2s");
    }

    @Test
    void aWaitIsSpokenTheWayAPersonWouldWriteIt() {
        assertThat(RetryNotice.spoken(999)).isEqualTo("999ms");
        assertThat(RetryNotice.spoken(1_000)).isEqualTo("1s");
        assertThat(RetryNotice.spoken(59_999)).isEqualTo("59s");
        assertThat(RetryNotice.spoken(60_000)).isEqualTo("1m 0s");
        assertThat(RetryNotice.spoken(125_000)).isEqualTo("2m 5s");
    }
}
