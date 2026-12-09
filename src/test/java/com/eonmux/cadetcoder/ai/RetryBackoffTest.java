package com.eonmux.cadetcoder.ai;

import org.junit.After;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How long a request waits between attempts, and what the setting that scales it accepts.
 */
public class RetryBackoffTest {

    @After
    public void forgetTheSetting() {
        System.clearProperty(RetryBackoff.PROPERTY);
    }

    @Test
    public void unsetTheWaitGrowsBySecondsWithTheAttempt() {
        System.clearProperty(RetryBackoff.PROPERTY);

        assertThat(RetryBackoff.millisAfter(1)).isEqualTo(1_000L);
        assertThat(RetryBackoff.millisAfter(2)).isEqualTo(2_000L);
    }

    @Test
    public void anAttemptNumberBelowOneWaitsAsTheFirstDoes() {
        System.setProperty(RetryBackoff.PROPERTY, "100");

        assertThat(RetryBackoff.millisAfter(0)).isEqualTo(100L);
    }

    @Test
    public void theSettingScalesTheWait() {
        System.setProperty(RetryBackoff.PROPERTY, " 250 ");

        assertThat(RetryBackoff.millisAfter(2)).isEqualTo(500L);
    }

    @Test
    public void zeroRemovesTheWait() throws InterruptedException {
        System.setProperty(RetryBackoff.PROPERTY, "0");

        long waited = RetryBackoff.pauseAfter(3);

        assertThat(waited).isZero();
    }

    @Test
    public void aSettingThatIsNotANumberOrIsNegativeLeavesTheDefault() {
        System.setProperty(RetryBackoff.PROPERTY, "soon");
        long unparseable = RetryBackoff.millisAfter(1);
        System.setProperty(RetryBackoff.PROPERTY, "-5");
        long negative = RetryBackoff.millisAfter(1);

        assertThat(unparseable).isEqualTo(RetryBackoff.DEFAULT_MILLIS);
        assertThat(negative).isEqualTo(RetryBackoff.DEFAULT_MILLIS);
    }

    @Test
    public void theManagersPublicNamesAreTheBackoffsOwn() {
        assertThat(CompletionService.RETRY_BACKOFF_PROPERTY).isEqualTo("cadet.ai.retryBackoffMs");
        assertThat(CompletionService.DEFAULT_RETRY_BACKOFF_MS).isEqualTo(1_000L);
    }
}
