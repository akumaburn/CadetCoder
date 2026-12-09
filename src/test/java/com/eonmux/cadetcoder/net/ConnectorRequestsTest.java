package com.eonmux.cadetcoder.net;

import com.eonmux.cadetcoder.testing.TestClock;
import org.junit.jupiter.api.Test;

import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class ConnectorRequestsTest {

    private static BackendSettings.Builder keyed(String key) {
        return BackendSettings.builder("m").apiKey(key).clock(TestClock.standing());
    }

    @Test
    void noSchemeMeansABearerToken() {
        // Act
        ConnectorRequests requests = new ConnectorRequests(keyed("k").build());

        // Assert
        assertThat(requests.authScheme()).isEqualTo(AuthScheme.BEARER);
        assertThat(requests.post("https://api/v1/x", "{}", 5).headers().firstValue("Authorization"))
                .contains("Bearer k");
    }

    @Test
    void theQueryParametersAreAppendedEncodedAndInTheOrderGiven() {
        // Arrange
        Map<String, String> query = new LinkedHashMap<>();
        query.put("api-version", "2024-06-01");
        query.put("name", "a b&c");
        ConnectorRequests requests = new ConnectorRequests(
                keyed("k").authScheme(AuthScheme.BEARER).queryParams(query).build());

        // Act / Assert
        assertThat(requests.address("https://api/v1/chat"))
                .isEqualTo("https://api/v1/chat?api-version=2024-06-01&name=a+b%26c");
        assertThat(requests.address("https://api/v1/chat?x=1"))
                .isEqualTo("https://api/v1/chat?x=1&api-version=2024-06-01&name=a+b%26c");
    }

    @Test
    void noQueryParametersLeaveTheAddressAlone() {
        BackendSettings settings = keyed("k").authScheme(AuthScheme.BEARER)
                                             .headers(Map.of()).queryParams(Map.of()).build();
        assertThat(new ConnectorRequests(settings).address("https://api/v1")).isEqualTo("https://api/v1");
    }

    @Test
    void aPostCarriesTheCredentialTheHeadersAndTheTimeout() {
        // Arrange
        ConnectorRequests requests = new ConnectorRequests(
                keyed("secret").authScheme(AuthScheme.API_KEY_HEADER)
                               .headers(Map.of("X-Title", "Cadet")).build());

        // Act
        HttpRequest request = requests.post("https://api/v1/chat", "{\"a\":1}", 17);

        // Assert
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.timeout()).contains(Duration.ofSeconds(17));
        assertThat(request.headers().firstValue("Content-Type")).contains("application/json");
        assertThat(request.headers().firstValue("api-key")).contains("secret");
        assertThat(request.headers().firstValue("X-Title")).contains("Cadet");
        assertThat(request.bodyPublisher().orElseThrow().contentLength()).isEqualTo(7);
    }

    @Test
    void theCredentialIsAskedForAgainOnEveryRequest() {
        // Arrange
        AtomicInteger     asked    = new AtomicInteger();
        ConnectorRequests requests = new ConnectorRequests(
                keyed("stale").apiKeySource(() -> "fresh-" + asked.incrementAndGet()).build());

        // Act
        String first  = requests.post("https://api/v1", "{}", 5).headers().firstValue("Authorization").orElseThrow();
        String second = requests.post("https://api/v1", "{}", 5).headers().firstValue("Authorization").orElseThrow();

        // Assert
        assertThat(first).isEqualTo("Bearer fresh-1");
        assertThat(second).isEqualTo("Bearer fresh-2");
    }

    @Test
    void noSourceSendsTheKeyItWasGiven() {
        // Arrange
        ConnectorRequests requests = new ConnectorRequests(keyed("kept").apiKeySource(null).build());

        // Act / Assert
        assertThat(requests.post("https://api/v1", "{}", 5).headers().firstValue("Authorization"))
                .contains("Bearer kept");
    }

    @Test
    void theConfiguredMapsAreCopiedSoALaterChangeDoesNotReachTheWire() {
        // Arrange
        Map<String, String> headers = new LinkedHashMap<>(Map.of("X-Session", "one"));
        ConnectorRequests   requests = new ConnectorRequests(keyed("k").headers(headers).build());

        // Act
        headers.put("X-Session", "two");

        // Assert
        assertThat(requests.post("https://api/v1", "{}", 5).headers().firstValue("X-Session")).contains("one");
    }
}
