package com.eonmux.cadetcoder.net;

import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.testing.Await;
import com.eonmux.cadetcoder.testing.TestClock;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Retry behaviour of the shared send loop: transient failures are repeated with backoff, terminal
 * ones are handed straight back to the backend, and an unreachable endpoint surfaces as a typed
 * transport failure instead of an opaque IOException.
 */
public class AbstractLLMBackendRetryTest {

    private static final String ENDPOINT = "http://localhost:9/v1";

    private HttpClient  mockHttpClient;
    private TestBackend backend;
    private HttpRequest request;

    @Before
    public void setUp() {
        // Keep the backoff imperceptible; the delay values themselves are covered by RetryPolicyTest.
        System.setProperty(RetryPolicy.BASE_DELAY_MS_PROPERTY, "1");
        System.setProperty(RetryPolicy.MAX_DELAY_MS_PROPERTY, "5");

        mockHttpClient = mock(HttpClient.class);
        backend        = new TestBackend("test-model", ENDPOINT, mockHttpClient);
        request        = HttpRequest.newBuilder().uri(URI.create(ENDPOINT + "/chat/completions"))
                                    .GET().build();
    }

    @After
    public void tearDown() {
        System.clearProperty(RetryPolicy.BASE_DELAY_MS_PROPERTY);
        System.clearProperty(RetryPolicy.MAX_DELAY_MS_PROPERTY);
        System.clearProperty(RetryPolicy.MAX_ATTEMPTS_PROPERTY);
    }

    @Test
    public void successfulResponseIsReturnedWithoutRetrying() throws Exception {
        HttpResponse<String> ok = response(200, "{}", null);
        when(mockHttpClient.sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(CompletableFuture.completedFuture(ok));

        HttpResponse<String> result = backend.send(request);

        assertThat(result.statusCode()).isEqualTo(200);
        verify(mockHttpClient, times(1)).sendAsync(any(HttpRequest.class), any());
    }

    @Test
    public void rateLimitIsRetriedAndThenSucceeds() throws Exception {
        HttpResponse<String> rateLimited = response(429, "slow down", null);
        HttpResponse<String> ok          = response(200, "{}", null);
        when(mockHttpClient.sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(CompletableFuture.completedFuture(rateLimited))
                .thenReturn(CompletableFuture.completedFuture(ok));

        HttpResponse<String> result = backend.send(request);

        assertThat(result.statusCode()).isEqualTo(200);
        verify(mockHttpClient, times(2)).sendAsync(any(HttpRequest.class), any());
    }

    @Test
    public void serverErrorsAreRetriedUntilTheyClear() throws Exception {
        // Well past any count a fixed limit would have used: a provider that is down is asked again
        // for as long as it takes.
        HttpResponse<String> unavailable = response(503, "unavailable", null);
        HttpResponse<String> ok          = response(200, "{}", null);
        org.mockito.stubbing.OngoingStubbing<CompletableFuture<HttpResponse<String>>> answers =
                when(mockHttpClient.sendAsync(any(HttpRequest.class),
                                              any(HttpResponse.BodyHandler.class)));
        for (int i = 0; i < 40; i++) {
            answers = answers.thenReturn(CompletableFuture.completedFuture(unavailable));
        }
        answers.thenReturn(CompletableFuture.completedFuture(ok));

        HttpResponse<String> result = backend.send(request);

        assertThat(result.statusCode()).isEqualTo(200);
        verify(mockHttpClient, times(41)).sendAsync(any(HttpRequest.class), any());
    }

    @Test
    public void serverErrorsStopAtALimitWhenOneIsSet() throws Exception {
        System.setProperty(RetryPolicy.MAX_ATTEMPTS_PROPERTY, "4");
        HttpResponse<String> unavailable = response(503, "unavailable", null);
        when(mockHttpClient.sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(CompletableFuture.completedFuture(unavailable));

        HttpResponse<String> result = backend.send(request);

        // The final failing response comes back so the backend can log and map it.
        assertThat(result.statusCode()).isEqualTo(503);
        verify(mockHttpClient, times(4)).sendAsync(any(HttpRequest.class), any());
    }

    @Test (timeout = 30_000)
    public void aWaitBeforeTheNextAttemptEndsWhenAStopIsAsked() throws Exception {
        // The wait can be half an hour long, so it has to end on F2 rather than at its end.
        System.setProperty(RetryPolicy.BASE_DELAY_MS_PROPERTY, "600000");
        System.setProperty(RetryPolicy.MAX_DELAY_MS_PROPERTY, "600000");
        HttpResponse<String> unavailable = response(503, "unavailable", null);
        AtomicBoolean        attempted   = new AtomicBoolean();
        when(mockHttpClient.sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenAnswer(call -> {
                    attempted.set(true);
                    return CompletableFuture.completedFuture(unavailable);
                });
        // The stop is asked for from another thread once the first attempt has gone out, which is
        // when the wait before the second one begins.
        Thread stopper = new Thread(() -> {
            Await.until("the first attempt to be sent", attempted::get);
            com.eonmux.cadetcoder.util.InterruptSignal.request();
        });
        long started = System.nanoTime();
        stopper.start();
        try {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> backend.send(request))
                    .isInstanceOfSatisfying(LLMException.class, stopped ->
                            assertThat(stopped.getKind()).isEqualTo(LLMException.Kind.STOPPED));
        } finally {
            stopper.join();
            com.eonmux.cadetcoder.util.InterruptSignal.clear();
        }
        assertThat(java.time.Duration.ofNanos(System.nanoTime() - started))
                .isLessThan(java.time.Duration.ofSeconds(5));
    }

    /** A wait set to zero has nothing to sleep through, and still ends on a stop. */
    @Test
    public void aRetryWithNoWaitStillEndsWhenAStopIsAsked() throws Exception {
        System.setProperty(RetryPolicy.BASE_DELAY_MS_PROPERTY, "0");
        HttpResponse<String> unavailable = response(503, "unavailable", null);
        when(mockHttpClient.sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenAnswer(call -> {
                    com.eonmux.cadetcoder.util.InterruptSignal.request();
                    return CompletableFuture.completedFuture(unavailable);
                });
        try {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> backend.send(request))
                    .isInstanceOfSatisfying(LLMException.class, stopped ->
                            assertThat(stopped.getKind()).isEqualTo(LLMException.Kind.STOPPED));
        } finally {
            com.eonmux.cadetcoder.util.InterruptSignal.clear();
        }
        verify(mockHttpClient, times(1)).sendAsync(any(HttpRequest.class), any());
    }

    @Test
    public void authFailuresAreNeverRetried() throws Exception {
        HttpResponse<String> forbidden = response(403, "forbidden", null);
        when(mockHttpClient.sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(CompletableFuture.completedFuture(forbidden));

        HttpResponse<String> result = backend.send(request);

        assertThat(result.statusCode()).isEqualTo(403);
        verify(mockHttpClient, times(1)).sendAsync(any(HttpRequest.class), any());
    }

    @Test
    public void badRequestsAreNeverRetried() throws Exception {
        HttpResponse<String> badRequest = response(400, "bad request", null);
        when(mockHttpClient.sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(CompletableFuture.completedFuture(badRequest));

        HttpResponse<String> result = backend.send(request);

        assertThat(result.statusCode()).isEqualTo(400);
        verify(mockHttpClient, times(1)).sendAsync(any(HttpRequest.class), any());
    }

    @Test
    public void aRetryAfterLongerThanTheCapIsWaitedForUpToTheCap() throws Exception {
        // An hour asked for; the cap in this test is five milliseconds. The request is made again
        // after the cap rather than given up on.
        HttpResponse<String> rateLimited = response(429, "slow down", "3600");
        HttpResponse<String> ok          = response(200, "{}", null);
        when(mockHttpClient.sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(CompletableFuture.completedFuture(rateLimited))
                .thenReturn(CompletableFuture.completedFuture(ok));

        HttpResponse<String> result = backend.send(request);

        assertThat(result.statusCode()).isEqualTo(200);
        verify(mockHttpClient, times(2)).sendAsync(any(HttpRequest.class), any());
    }

    @Test
    public void anAccountWithNoAllowanceLeftIsAskedOnce() throws Exception {
        // Z.ai sends an empty balance as a 429; retrying it only delays the real reason.
        TestBackend zai = new TestBackend("test-model", ENDPOINT, "zai", mockHttpClient);
        HttpResponse<String> noBalance = response(429,
                "{\"error\":{\"code\":\"1113\",\"message\":\"Insufficient balance\"}}", null);
        when(mockHttpClient.sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(CompletableFuture.completedFuture(noBalance));

        HttpResponse<String> result = zai.send(request);

        assertThat(result.statusCode()).isEqualTo(429);
        verify(mockHttpClient, times(1)).sendAsync(any(HttpRequest.class), any());
    }

    @Test
    public void thatPlatformsRealRateLimitIsStillRetried() throws Exception {
        TestBackend zai = new TestBackend("test-model", ENDPOINT, "zai", mockHttpClient);
        HttpResponse<String> rateLimited = response(429,
                "{\"error\":{\"code\":\"1302\",\"message\":\"Rate limit reached\"}}", null);
        HttpResponse<String> ok = response(200, "{}", null);
        when(mockHttpClient.sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(CompletableFuture.completedFuture(rateLimited))
                .thenReturn(CompletableFuture.completedFuture(ok));

        assertThat(zai.send(request).statusCode()).isEqualTo(200);
        verify(mockHttpClient, times(2)).sendAsync(any(HttpRequest.class), any());
    }

    @Test
    public void ioFailuresAreReportedAsTransportFailuresOnceALimitEndsTheRetries()
            throws Exception {
        System.setProperty(RetryPolicy.MAX_ATTEMPTS_PROPERTY, "3");
        when(mockHttpClient.sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(CompletableFuture.failedFuture(new IOException("Connection refused")));

        assertThatThrownBy(() -> backend.send(request))
                .isInstanceOf(LLMTransportException.class)
                .hasMessageContaining("Cannot reach " + ENDPOINT + "/chat/completions")
                .hasMessageContaining("Connection refused")
                .hasCauseInstanceOf(IOException.class);

        verify(mockHttpClient, times(3)).sendAsync(any(HttpRequest.class), any());
    }

    @Test
    public void aTransientIoFailureRecoversOnRetry() throws Exception {
        HttpResponse<String> ok = response(200, "{}", null);
        when(mockHttpClient.sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(CompletableFuture.failedFuture(new IOException("connection reset")))
                .thenReturn(CompletableFuture.completedFuture(ok));

        HttpResponse<String> result = backend.send(request);

        assertThat(result.statusCode()).isEqualTo(200);
        verify(mockHttpClient, times(2)).sendAsync(any(HttpRequest.class), any());
    }

    @Test
    public void theAttemptCapIsConfigurable() throws Exception {
        System.setProperty(RetryPolicy.MAX_ATTEMPTS_PROPERTY, "2");
        HttpResponse<String> serverError = response(500, "boom", null);
        when(mockHttpClient.sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(CompletableFuture.completedFuture(serverError));

        backend.send(request);

        verify(mockHttpClient, times(2)).sendAsync(any(HttpRequest.class), any());
    }

    @Test
    public void aNullRequestIsRejectedAtTheBoundary() {
        assertThatThrownBy(() -> backend.send(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("request");
    }

    @SuppressWarnings ("unchecked")
    private static HttpResponse<String> response(int status, String body, String retryAfter) {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        // The body is stubbed for every status, 200 included: the send loop now inspects a
        // successful payload too, because a provider error can arrive under a 200.
        when(response.body()).thenReturn(body);
        when(response.headers()).thenReturn(retryAfter != null
                                            ? HttpHeaders.of(Map.of("Retry-After", List.of(retryAfter)),
                                                             (k, v) -> true)
                                            : HttpHeaders.of(Map.of(), (k, v) -> true));
        return response;
    }

    /** Minimal backend that only exercises the inherited send loop. */
    private static final class TestBackend extends AbstractLLMBackend {

        TestBackend(String modelName, String apiEndpoint, HttpClient client) {
            this(modelName, apiEndpoint, null, client);
        }

        TestBackend(String modelName, String apiEndpoint, String providerId, HttpClient client) {
            super(modelName, apiEndpoint, providerId, new BackendLink(client, TestClock.standing()));
        }

        HttpResponse<String> send(HttpRequest request) {
            return sendWithRetry(request);
        }

        @Override
        public String complete(PromptData promptData, Map<String, Object> parameters) {
            throw new UnsupportedOperationException("not used");
        }

        @Override
        public boolean isAvailable() {
            return true;
        }
    }
}
