package com.eonmux.cadetcoder.net;

import com.eonmux.cadetcoder.util.InterruptSignal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RetryPauseTest {

    private static final ProviderExchange TARGET = ProviderExchange.to("openai", "gpt-x", "https://api/v1");

    @BeforeEach
    void setUp() {
        InterruptSignal.clear();
        Thread.interrupted();
    }

    @AfterEach
    void tearDown() {
        InterruptSignal.clear();
        Thread.interrupted();
    }

    @Test
    void aShortWaitEndsOnItsOwn() {
        // Act / Assert
        assertThatCode(() -> RetryPause.pause(5, TARGET)).doesNotThrowAnyException();
    }

    @Test
    void aStopAskedForBeforeTheWaitEndsItAtOnceEvenWhenThereIsNothingToWait() {
        // Arrange
        InterruptSignal.request();

        // Act / Assert
        assertThatThrownBy(() -> RetryPause.pause(0, TARGET))
                .isInstanceOfSatisfying(LLMException.class, stopped -> {
                    assertThat(stopped.getKind()).isEqualTo(LLMException.Kind.STOPPED);
                    assertThat(stopped.getProvider()).isEqualTo("openai");
                });
    }

    @Test
    void aStopEndsALongWaitWithoutSittingItOut() {
        // Arrange
        InterruptSignal.request();
        long started = System.nanoTime();

        // Act / Assert
        assertThatThrownBy(() -> RetryPause.pause(60_000, TARGET))
                .isInstanceOfSatisfying(LLMException.class,
                        stopped -> assertThat(stopped.getKind()).isEqualTo(LLMException.Kind.STOPPED));
        assertThat(System.nanoTime() - started).isLessThan(5_000_000_000L);
    }

    @Test
    void anInterruptedThreadIsReportedAsStoppedAndKeepsItsInterrupt() {
        // Arrange
        Thread.currentThread().interrupt();

        // Act / Assert
        assertThatThrownBy(() -> RetryPause.pause(60_000, TARGET))
                .isInstanceOfSatisfying(LLMException.class, stopped -> {
                    assertThat(stopped.getKind()).isEqualTo(LLMException.Kind.STOPPED);
                    assertThat(stopped.getCause()).isInstanceOf(InterruptedException.class);
                });
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
    }
}
