package com.eonmux.cadetcoder.commands;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ProtocolException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What one request to an Instant Answer API sends, and what it accepts back.
 *
 * <p>The API is a server on loopback standing where DuckDuckGo stands in the program, so the
 * request's shape, the redirects and the size cap are shown without reaching a real search
 * service.</p>
 */
class InstantAnswerFetchTest {

    private final AtomicReference<String> askedFor = new AtomicReference<>();

    private HttpServer         server;
    private InstantAnswerFetch fetch;

    @BeforeEach
    void startTheApi() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            askedFor.set(exchange.getRequestURI().getRawQuery());
            answer(exchange, 200, "{\"RelatedTopics\":[]}", null);
        });
        server.createContext("/moved/", exchange -> answer(exchange, 301, "", "/"));
        server.createContext("/failing/", exchange -> answer(exchange, 503, "unavailable", null));
        server.createContext("/endless/", exchange -> answer(exchange, 302, "", "/endless/"));
        server.createContext("/huge/", exchange -> answer(
                exchange, 200, "x".repeat(InstantAnswerFetch.MAX_RESPONSE_LENGTH + 10), null));
        server.start();
        fetch = at("/");
    }

    @AfterEach
    void stopTheApi() {
        server.stop(0);
    }

    private InstantAnswerFetch at(String path) {
        return new InstantAnswerFetch(
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path));
    }

    private static void answer(HttpExchange exchange, int status, String body, String location)
            throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        if (location != null) {
            exchange.getResponseHeaders().add("Location", location);
        }
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    @Test
    void theQueryIsSentEncodedAndAsksForPlainJson() throws Exception {
        WebSearchPage page = fetch.fetch("java & streams");

        assertThat(askedFor.get()).isEqualTo("q=java+%26+streams&format=json&no_html=1");
        assertThat(page.body()).isEqualTo("{\"RelatedTopics\":[]}");
        assertThat(page.truncated()).isFalse();
    }

    @Test
    void aRedirectIsFollowedToTheAnswer() throws Exception {
        WebSearchPage page = at("/moved/").fetch("anything");

        assertThat(page.body()).isEqualTo("{\"RelatedTopics\":[]}");
    }

    @Test
    void anAnswerOtherThanOkIsAFailureNamingTheStatus() {
        assertThatThrownBy(() -> at("/failing/").fetch("anything"))
                .isInstanceOf(ProtocolException.class)
                .hasMessage("Search API error: 503");
    }

    @Test
    void aRedirectChainWithNoEndIsGivenUpOn() {
        assertThatThrownBy(() -> at("/endless/").fetch("anything"))
                .isInstanceOf(ProtocolException.class)
                .hasMessage("Too many redirects following search request");
    }

    @Test
    void aBodyPastTheCapIsCutAndSaysSo() throws Exception {
        WebSearchPage page = at("/huge/").fetch("anything");

        assertThat(page.truncated()).isTrue();
        assertThat(page.body()).hasSize(InstantAnswerFetch.MAX_RESPONSE_LENGTH);
    }
}
