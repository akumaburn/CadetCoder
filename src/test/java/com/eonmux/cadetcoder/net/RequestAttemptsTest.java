package com.eonmux.cadetcoder.net;

import com.eonmux.cadetcoder.testing.TestClock;
import com.eonmux.cadetcoder.util.InterruptSignal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RequestAttemptsTest {

    private static final ProviderExchange TARGET  = ProviderExchange.to("openai", "gpt-x", "https://api/v1");
    private static final String           ADDRESS = "https://api/v1/chat/completions";
    private static final RetryPolicy      TWICE   = new RetryPolicy(2, 1L, 1L, new Random(7));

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

    private static HttpRequest request() {
        return HttpRequest.newBuilder(URI.create(ADDRESS)).GET().build();
    }

    @SuppressWarnings ("unchecked")
    private static HttpResponse<String> response(int status, String body) {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(body);
        when(response.headers()).thenReturn(HttpHeaders.of(Map.of(), (a, b) -> true));
        return response;
    }

    /** A transport that answers with each of these in turn. */
    private static RequestAttempts answering(List<HttpResponse<String>> replies, RetryPolicy policy) {
        Deque<HttpResponse<String>> queue = new ArrayDeque<>(replies);
        return new RequestAttempts(request -> queue.removeFirst(), TARGET, policy, TestClock.standing());
    }

    @Test
    void anAnswerOnTheFirstAttemptIsHandedBack() {
        // Arrange
        HttpResponse<String> ok = response(200, "{\"choices\":[]}");

        // Act
        HttpResponse<String> got = answering(List.of(ok), TWICE).send(RequestAttemptsTest::request);

        // Assert
        assertThat(got).isSameAs(ok);
    }

    @Test
    void aRetryableStatusIsAskedAgainAndTheRequestIsBuiltAfresh() {
        // Arrange
        HttpResponse<String> busy = response(503, "busy");
        HttpResponse<String> ok   = response(200, "{\"choices\":[]}");
        AtomicInteger        built = new AtomicInteger();

        // Act
        HttpResponse<String> got = answering(List.of(busy, ok), TWICE).send(() -> {
            built.incrementAndGet();
            return request();
        });

        // Assert
        assertThat(got).isSameAs(ok);
        assertThat(built).hasValue(2);
    }

    @Test
    void aRetryableStatusThatOutlastsThePolicyIsHandedBackForTheCallerToReport() {
        // Arrange
        HttpResponse<String> busy  = response(503, "busy");
        HttpResponse<String> again = response(503, "still busy");

        // Act
        HttpResponse<String> got = answering(List.of(busy, again), TWICE).send(RequestAttemptsTest::request);

        // Assert
        assertThat(got).isSameAs(again);
    }

    @Test
    void aRejectionIsNotRetried() {
        // Arrange
        HttpResponse<String> rejected = response(400, "bad");

        // Act
        HttpResponse<String> got = answering(List.of(rejected), TWICE).send(RequestAttemptsTest::request);

        // Assert
        assertThat(got).isSameAs(rejected);
    }

    @Test
    void anUnreachableEndpointOnEveryAttemptIsATransportFailureNamingTheAddress() {
        // Arrange
        RequestAttempts attempts = new RequestAttempts(request -> {
            throw new IOException("refused");
        }, TARGET, TWICE, TestClock.standing());

        // Act / Assert
        assertThatThrownBy(() -> attempts.send(RequestAttemptsTest::request))
                .isInstanceOfSatisfying(LLMTransportException.class, failure -> {
                    assertThat(failure.getEndpoint()).isEqualTo(ADDRESS);
                    assertThat(failure.getCause()).hasMessage("refused");
                });
    }

    @Test
    void anOkThatCarriesNoCompletionIsRetriedAsATransportFailure() {
        // Arrange
        HttpResponse<String> cutOff = response(200, "{\"choices\":[{\"message\":");

        // Act / Assert
        assertThatThrownBy(() -> answering(List.of(cutOff, cutOff), TWICE).send(RequestAttemptsTest::request))
                .isInstanceOfSatisfying(LLMTransportException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(200));
    }

    @Test
    void anOkCarryingTheProvidersOwnErrorIsReportedInItsWords() {
        // Arrange
        HttpResponse<String> refused =
                response(200, "{\"error\":{\"message\":\"model not enabled for this key\"}}");

        // Act / Assert
        assertThatThrownBy(() -> answering(List.of(refused), TWICE).send(RequestAttemptsTest::request))
                .isInstanceOf(LLMProtocolException.class)
                .hasMessageContaining("model not enabled for this key");
    }

    @Test
    void anInterruptedWaitIsAStopAndIsNeverRetried() {
        // Arrange
        AtomicInteger sent = new AtomicInteger();
        RequestAttempts attempts = new RequestAttempts(request -> {
            sent.incrementAndGet();
            throw new InterruptedException("stop");
        }, TARGET, TWICE, TestClock.standing());

        // Act / Assert
        assertThatThrownBy(() -> attempts.send(RequestAttemptsTest::request))
                .isInstanceOfSatisfying(LLMException.class,
                        stopped -> assertThat(stopped.getKind()).isEqualTo(LLMException.Kind.STOPPED));
        assertThat(sent).hasValue(1);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
    }

    @Test
    void nothingToSendIsRefusedOutright() {
        // Arrange
        RequestAttempts attempts = answering(List.of(), TWICE);

        // Act / Assert
        assertThatThrownBy(() -> attempts.send(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> attempts.send(() -> null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RequestAttempts(null, TARGET, TWICE, TestClock.standing()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
