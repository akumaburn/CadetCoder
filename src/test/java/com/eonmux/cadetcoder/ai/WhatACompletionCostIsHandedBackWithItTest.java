package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.ai.metrics.ReportedUsage;
import com.eonmux.cadetcoder.ai.metrics.TokenUsage;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.net.LLMException;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * What one request cost has to leave {@link CompletionService} with the words it paid for.
 *
 * <h2>The defect these lock out</h2>
 *
 * <p>{@code complete} answered with a bare {@link String}. The figures every request already
 * produces -- the provider's own usage block, or the estimate standing in for it -- were built,
 * printed once, and dropped on the floor. Anything downstream that has to know what a run has spent
 * was left to guess by re-counting the characters it sent, which is a different number from the one
 * the provider billed; a driver that stops on a token allowance would then stop at the wrong
 * place, in whichever direction the guess happened to be wrong.</p>
 *
 * <p>The interrupt case is the same defect wearing different clothes: the sentence
 * {@code "AI completion interrupted."} was handed back as though the model had said it, so a caller
 * parsed a control-flow event as an answer and charged nothing for it.</p>
 */
class WhatACompletionCostIsHandedBackWithItTest {

    /** What the "provider" reports: 800 cached in, 200 new in, 55 out. */
    private static final TokenUsage REPORTED = new TokenUsage(800, 200, 55);

    /** The client the tool is connected to; each test says how it answers. */
    private AIClient connected;

    private final TestServices services = TestServices.answeredBy(new ModelChoice() {
        @Override
        public AIClient choose() {
            return connected;
        }

        @Override
        public AIClient forModel(String model) {
            return connected;
        }
    });

    @BeforeEach
    void setUp() {
        System.setProperty(CompletionService.RETRY_BACKOFF_PROPERTY, "0");
        ReportedUsage.clear();
    }

    @AfterEach
    void tearDown() {
        System.clearProperty(CompletionService.RETRY_BACKOFF_PROPERTY);
        ReportedUsage.clear();
        // An interrupt left standing here would make the next test's first blocking call throw.
        Thread.interrupted();
    }

    /**
     * Stands a {@link CompletionService} up on a client that answers however the caller says.
     *
     * @param answering what the backend does when it is asked
     */
    private CompletionService managerAnswering(Answer answering) throws Exception {
        AIClient api = mock(AIClient.class);
        when(api.isAvailable()).thenReturn(true);
        when(api.getModelName()).thenReturn("test-api-model");
        when(api.complete(any(PromptData.class), anyMap())).thenAnswer(call -> answering.answer());
        connected = api;
        return services.completions();
    }

    /** What the backend does when it is asked. */
    private interface Answer {
        String answer() throws Exception;
    }

    /** The settings every completion is made with, handed over the way the program hands them over. */
    private void configured() {
        AiConfig ai = services.settings().getAi();
        ai.setApiEndpoint("http://localhost:8012");
        ai.setModel("test-model");
    }

    @Test
    void theCountsAProviderReportedComeBackWithTheAnswerItReportedThemFor() throws Exception {
        configured();

        CompletionService manager = managerAnswering(() -> {
            ReportedUsage.report(REPORTED);
            return "an answer";
        });

        Completion completion =
                manager.completeMeasured(new PromptData("system", "user"), new HashMap<>());

        assertThat(completion.text()).isEqualTo("an answer");
        assertThat(completion.tokensIn()).isEqualTo(1_000L);
        assertThat(completion.tokensOut()).isEqualTo(55L);
        assertThat(completion.estimated()).isFalse();
    }

    /**
     * A retried request is billed once per attempt, and every attempt sends the same prompt, so
     * the prompt's size is one attempt's count.
     */
    @Test
    void aRetriedRequestIsBilledPerAttemptAndItsPromptMeasuredOnce() throws Exception {
        configured();
        java.util.concurrent.atomic.AtomicInteger attempts =
                new java.util.concurrent.atomic.AtomicInteger();

        CompletionService manager = managerAnswering(() -> {
            ReportedUsage.report(REPORTED);
            return attempts.incrementAndGet() == 1 ? "   " : "an answer";
        });

        Completion completion =
                manager.completeMeasured(new PromptData("system", "user"), new HashMap<>());

        assertThat(completion.tokensIn()).isEqualTo(2_000L);
        assertThat(completion.promptTokens()).isEqualTo(1_000L);
    }

    @Test
    void aProviderThatReportsNothingStillSaysWhatItCostAndSaysItIsAGuess() throws Exception {
        configured();

        CompletionService manager = managerAnswering(() -> "an answer");

        Completion completion =
                manager.completeMeasured(new PromptData("system", "user"), new HashMap<>());

        assertThat(completion.text()).isEqualTo("an answer");
        assertThat(completion.tokensIn()).isPositive();
        assertThat(completion.tokensOut()).isPositive();
        assertThat(completion.estimated()).isTrue();
    }

    @Test
    void theCallThatOnlyWantedTheWordsStillGetsExactlyTheWords() throws Exception {
        configured();

        CompletionService manager = managerAnswering(() -> {
            ReportedUsage.report(REPORTED);
            return "an answer";
        });

        assertThat(manager.complete(new PromptData("system", "user"), new HashMap<>()))
                .isEqualTo("an answer");
    }

    @Test
    void aRequestThatWasInterruptedIsNotHandedBackAsSomethingTheModelSaid() throws Exception {
        configured();

        CompletionService manager = managerAnswering(() -> {
            throw new InterruptedException("stopped");
        });

        // The kind rather than the wording. What the caller acts on is that this one is not
        // retryable: reported as a transport failure, as it once was, a deliberate stop was
        // offered back to the user as something to try again.
        assertThatThrownBy(() -> manager.complete(new PromptData("system", "user"),
                                                  new HashMap<>()))
                .isInstanceOf(LLMException.class)
                .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.type(LLMException.class))
                .satisfies(failure -> {
                    assertThat(failure.getKind()).isEqualTo(LLMException.Kind.STOPPED);
                    assertThat(failure.getKind().isRetryable()).isFalse();
                    assertThat(failure.getMessage()).contains("stopped");
                });

        // The interrupt has to survive the call: swallowing it leaves a thread that has been
        // asked to stop carrying on as though it had not.
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
    }

    @Test
    void aCompletionCannotHaveCostLessThanNothing() {
        assertThatThrownBy(() -> new Completion("said", -1L, 0L, false, 0L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Completion("said", 0L, -1L, false, 0L))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aCompletionWithNothingInItIsEmptyRatherThanNull() {
        assertThat(new Completion(null, 1L, 1L, true, 1L).text()).isEmpty();
    }

    /**
     * A request that failed every attempt has to stop being in flight.
     *
     * <p><b>The defect</b>: the handle taken out before the first attempt was given back on each of
     * the three ways out of the loop -- the interrupt, the typed backend failure, the interrupt
     * while backing off -- and on none of the three ways out after it. Every exhausted request left
     * one behind, and the elapsed-time counter the shell reads off them ticks for as long as one is
     * outstanding. A user whose provider was down watched a request that ended minutes ago keep
     * counting for the rest of the session, and every later request's figures were summed with
     * it.</p>
     */
    @Test
    void arequestThatFailedEveryAttemptIsNoLongerInFlight() throws Exception {
        configured();

        CompletionService manager = managerAnswering(() -> "Error: Request failed with status 503");

        assertThatThrownBy(() -> manager.complete(new PromptData("system", "user"),
                                                  new HashMap<>()))
                .isInstanceOf(LLMException.class)
                .hasMessageContaining("AI completion failed after");

        assertThat(manager.metrics().inFlightStatus()).isEmpty();
        assertThat(manager.metrics().inFlightElapsedMillis()).isEmpty();
    }

    @Test
    void arequestEveryAttemptOfWhichThrewIsNoLongerInFlight() throws Exception {
        configured();

        CompletionService manager = managerAnswering(() -> {
            throw new IllegalStateException("the socket went away");
        });

        assertThatThrownBy(() -> manager.complete(new PromptData("system", "user"),
                                                  new HashMap<>()))
                .isInstanceOf(LLMException.class);

        assertThat(manager.metrics().inFlightStatus()).isEmpty();
        assertThat(manager.metrics().inFlightElapsedMillis()).isEmpty();
    }

    @Test
    void arequestThatWasAnsweredWithNothingEveryTimeIsNoLongerInFlight() throws Exception {
        configured();

        CompletionService manager = managerAnswering(() -> "   ");

        assertThatThrownBy(() -> manager.complete(new PromptData("system", "user"),
                                                  new HashMap<>()))
                .isInstanceOf(LLMException.class);

        assertThat(manager.metrics().inFlightStatus()).isEmpty();
        assertThat(manager.metrics().inFlightElapsedMillis()).isEmpty();
    }
}
