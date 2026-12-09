package com.eonmux.cadetcoder.net;

import com.eonmux.cadetcoder.ai.request.PromptData;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A request signed for AWS is signed for the attempt that carries it.
 *
 * <p><b>The defect</b>: the signature was computed once, and the same immutable request was handed
 * to the retry loop. A signature carries the moment it was made; AWS refuses one more than five
 * minutes old, and the backoff between attempts is measured in exactly those minutes. So a Bedrock
 * call that hit a transient failure and waited came back as a 403 nothing could recover from --
 * turning a retryable blip into a hard authentication error.</p>
 *
 * <p>The backend reads the signing time from the clock it is given. The clock here moves a minute
 * every time it is read, so each signing is told a time of its own. The signer itself is stood in
 * for, numbering its signatures, so which request carried which signature can be read off the
 * requests that were sent.</p>
 */
class AsignatureIsMadeForTheAttemptThatCarriesItTest {

    private static final Instant FIRST_READING = Instant.parse("2026-03-01T10:00:00Z");

    private HttpClient           transport;
    private SteppingClock        clock;
    private AmazonBedrockBackend backend;

    @BeforeEach
    void setUp() {
        System.setProperty(RetryPolicy.BASE_DELAY_MS_PROPERTY, "1");
        System.setProperty(RetryPolicy.MAX_DELAY_MS_PROPERTY, "5");

        transport = mock(HttpClient.class);
        clock     = new SteppingClock(FIRST_READING, Duration.ofMinutes(1));
        backend   = new AmazonBedrockBackend(
                BackendSettings.builder("anthropic.claude-v2").baseUrl("").region("us-east-1")
                               .awsCredentials(new AwsSigV4Signer.Credentials("AKIA", "secret", null))
                               .transport(transport).clock(clock)
                               .build());
    }

    @AfterEach
    void tearDown() {
        System.clearProperty(RetryPolicy.BASE_DELAY_MS_PROPERTY);
        System.clearProperty(RetryPolicy.MAX_DELAY_MS_PROPERTY);
    }

    private static HttpResponse<String> response(int status, String body) {
        @SuppressWarnings("unchecked")
        HttpResponse<String> reply = mock(HttpResponse.class);
        when(reply.statusCode()).thenReturn(status);
        when(reply.body()).thenReturn(body);
        when(reply.headers()).thenReturn(HttpHeaders.of(Map.of(), (a, b) -> true));
        when(reply.uri()).thenReturn(URI.create("https://bedrock-runtime.us-east-1.amazonaws.com"));
        return reply;
    }

    private static final String A_COMPLETION =
            "{\"output\":{\"message\":{\"content\":[{\"text\":\"hello\"}]}}}";

    @Test
    void everyAttemptCarriesAsignatureMadeForIt() throws Exception {
        // Both responses are built before any stubbing starts: creating a mock part-way through
        // stubbing another one is what Mockito reads as an unfinished stub.
        HttpResponse<String> unavailable = response(503, "unavailable");
        HttpResponse<String> answered    = response(200, A_COMPLETION);
        when(transport.sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(CompletableFuture.completedFuture(unavailable))
                .thenReturn(CompletableFuture.completedFuture(answered));

        List<Instant> signedAt = new ArrayList<>();
        try (MockedStatic<AwsSigV4Signer> signer = numberingSignatures(signedAt)) {
            backend.complete(new PromptData("be brief", "hello"), Map.of());
        }

        ArgumentCaptor<HttpRequest> sent = ArgumentCaptor.forClass(HttpRequest.class);
        verify(transport, times(2)).sendAsync(sent.capture(), any());

        assertThat(signedAt).as("signed once per attempt, not once per call").hasSize(2);
        assertThat(signedAt)
                .as("and each signing was made at a time of its own, the one the clock gave it")
                .doesNotHaveDuplicates();
        assertThat(clock.readings()).containsSubsequence(signedAt);

        List<String> carried = new ArrayList<>();
        for (HttpRequest request : sent.getAllValues()) {
            carried.add(request.headers().firstValue("Authorization").orElse("none"));
        }
        assertThat(carried)
                .as("the second attempt did not go out under the first attempt's signature")
                .containsExactly("signature-1", "signature-2");
    }

    @Test
    void asingleAttemptStillSignsExactlyOnce() throws Exception {
        HttpResponse<String> answered = response(200, A_COMPLETION);
        when(transport.sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(CompletableFuture.completedFuture(answered));

        List<Instant> signedAt = new ArrayList<>();
        try (MockedStatic<AwsSigV4Signer> signer = numberingSignatures(signedAt)) {
            backend.complete(new PromptData("be brief", "hello"), Map.of());
        }

        assertThat(signedAt).containsExactly(FIRST_READING);
    }

    /**
     * Stands in for the signer: each signature is numbered in the order it was made, and the time
     * it was made at is kept.
     */
    private static MockedStatic<AwsSigV4Signer> numberingSignatures(List<Instant> signedAt) {
        MockedStatic<AwsSigV4Signer> signer = mockStatic(AwsSigV4Signer.class);
        signer.when(() -> AwsSigV4Signer.signedHeaders(any(), any(), any(), any()))
              .thenAnswer(call -> {
                  signedAt.add(call.getArgument(3));
                  return Map.of("Authorization", "signature-" + signedAt.size(),
                                "X-Amz-Date", "stamp-" + signedAt.size());
              });
        return signer;
    }

    /** A clock that moves on by a fixed step every time it is read, and remembers each reading. */
    private static final class SteppingClock extends Clock {

        private final Duration      step;
        private final List<Instant> readings = new ArrayList<>();
        private       Instant       next;

        SteppingClock(Instant first, Duration step) {
            this.next = first;
            this.step = step;
        }

        @Override
        public synchronized Instant instant() {
            Instant now = next;
            readings.add(now);
            next = next.plus(step);
            return now;
        }

        synchronized List<Instant> readings() {
            return List.copyOf(readings);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            throw new UnsupportedOperationException("the signing clock is read in UTC only");
        }
    }
}
