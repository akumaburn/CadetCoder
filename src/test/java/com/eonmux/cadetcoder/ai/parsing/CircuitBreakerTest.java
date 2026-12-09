package com.eonmux.cadetcoder.ai.parsing;

import com.eonmux.cadetcoder.testing.ManualTicker;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CircuitBreakerTest {

    private final ManualTicker ticker = ManualTicker.standing();

    @Test
    void aClosedCircuitRunsTheOperation() throws CircuitBreaker.CircuitBreakerException {
        assertThat(new CircuitBreaker(2, 60_000, ticker).execute(() -> "done")).isEqualTo("done");
    }

    @Test
    void aFailureReachesTheCallerUnchanged() {
        IllegalStateException failure = new IllegalStateException("broken");
        CircuitBreaker breaker = new CircuitBreaker(5, 60_000, ticker);

        assertThatThrownBy(() -> breaker.execute(() -> { throw failure; })).isSameAs(failure);
    }

    @Test
    void consecutiveFailuresUpToTheThresholdOpenTheCircuit() {
        CircuitBreaker breaker = new CircuitBreaker(2, 60_000, ticker);
        failOnce(breaker);
        failOnce(breaker);

        assertThatThrownBy(() -> breaker.execute(() -> "never run"))
            .isInstanceOf(CircuitBreaker.CircuitBreakerException.class)
            .hasMessageContaining("OPEN");
    }

    @Test
    void aSuccessResetsTheCountOfConsecutiveFailures() throws CircuitBreaker.CircuitBreakerException {
        CircuitBreaker breaker = new CircuitBreaker(2, 60_000, ticker);
        failOnce(breaker);
        breaker.execute(() -> "fine");
        failOnce(breaker);

        assertThat(breaker.execute(() -> "still closed")).isEqualTo("still closed");
    }

    @Test
    void anOpenCircuitLetsOneOperationThroughAfterTheWaitAndClosesWhenItSucceeds()
            throws CircuitBreaker.CircuitBreakerException {
        CircuitBreaker breaker = new CircuitBreaker(1, 0, ticker);
        failOnce(breaker);

        assertThat(breaker.execute(() -> "test call")).isEqualTo("test call");
        failOnce(breaker);
        assertThat(breaker.execute(() -> "closed again")).isEqualTo("closed again");
    }

    @Test
    void anOpenCircuitRefusesOperationsUntilTheWaitIsOver() throws CircuitBreaker.CircuitBreakerException {
        CircuitBreaker breaker = new CircuitBreaker(1, 60_000, ticker);
        failOnce(breaker);
        ticker.advance(Duration.ofSeconds(59));

        assertThatThrownBy(() -> breaker.execute(() -> "refused"))
            .isInstanceOf(CircuitBreaker.CircuitBreakerException.class);

        ticker.advance(Duration.ofSeconds(1));
        assertThat(breaker.execute(() -> "let through")).isEqualTo("let through");
    }

    @Test
    void aFailedTestCallReopensTheCircuit() {
        CircuitBreaker breaker = new CircuitBreaker(1, 200, ticker);
        failOnce(breaker);
        ticker.advance(Duration.ofMillis(250));

        failOnce(breaker);

        assertThatThrownBy(() -> breaker.execute(() -> "refused"))
            .isInstanceOf(CircuitBreaker.CircuitBreakerException.class);
    }

    private static void failOnce(CircuitBreaker breaker) {
        assertThatThrownBy(() -> breaker.execute(() -> { throw new IllegalStateException("fail"); }))
            .isInstanceOf(IllegalStateException.class);
    }
}
