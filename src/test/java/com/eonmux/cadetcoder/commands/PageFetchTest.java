package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** One {@code webfetch} of one page against a server on this machine, redirects and all. */
class PageFetchTest {

    private static final int TIMEOUT_MILLIS = 5_000;

    private final AtomicInteger requests = new AtomicInteger();

    private TestOutputCapture output;
    private HttpServer        server;
    private String            base;

    @BeforeEach
    void setUp() throws IOException {
        output = new TestOutputCapture();
        output.startCapture();
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/page", exchange -> answer(exchange, 200, "hello page", null));
        server.createContext("/missing", exchange -> answer(exchange, 404, "gone", null));
        server.createContext("/hop", exchange -> answer(exchange, 302, "", "page"));
        server.createContext("/nowhere", exchange -> answer(exchange, 302, "", null));
        server.createContext("/loop", exchange -> answer(exchange, 302, "", "/loop"));
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
        output.stopCapture();
    }

    private void answer(HttpExchange exchange, int status, String body, String location)
            throws IOException {
        requests.incrementAndGet();
        if (location != null) {
            exchange.getResponseHeaders().add("Location", location);
        }
        exchange.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static PageFetch aFetch(boolean takenBack) {
        return new PageFetch(new LoggingCommandSupport() { }, () -> takenBack, TIMEOUT_MILLIS,
                             ManualTicker.standing());
    }

    @Test
    void aPageIsReadWithItsStatus() throws IOException, URISyntaxException {
        PageFetch.Outcome outcome = aFetch(false).fetch(base + "/page");

        assertThat(outcome.status()).isEqualTo(PageFetch.Status.FETCHED);
        assertThat(outcome.page().content()).isEqualTo("hello page");
        assertThat(outcome.page().responseCode()).isEqualTo(200);
        assertThat(outcome.page().url()).isEqualTo(base + "/page");
    }

    @Test
    void aRelativeRedirectIsFollowedAndThePageNamedByWhereItEnded()
            throws IOException, URISyntaxException {
        PageFetch.Outcome outcome = aFetch(false).fetch(base + "/hop");

        assertThat(outcome.status()).isEqualTo(PageFetch.Status.FETCHED);
        assertThat(outcome.page().content()).isEqualTo("hello page");
        assertThat(outcome.page().url()).isEqualTo(base + "/page");
    }

    @Test
    void aStatusOtherThanOkFailsWithTheCode() throws IOException, URISyntaxException {
        PageFetch.Outcome outcome = aFetch(false).fetch(base + "/missing");

        assertThat(outcome.status()).isEqualTo(PageFetch.Status.FAILED);
        assertThat(outcome.failure()).isEqualTo("HTTP error code: 404");
    }

    @Test
    void aRedirectWithoutLocationFails() throws IOException, URISyntaxException {
        PageFetch.Outcome outcome = aFetch(false).fetch(base + "/nowhere");

        assertThat(outcome.failure()).isEqualTo("Error: redirect missing Location header");
    }

    @Test
    void fiveRedirectsAreFollowedAndTheSixthIsRefused() throws IOException, URISyntaxException {
        PageFetch.Outcome outcome = aFetch(false).fetch(base + "/loop");

        assertThat(outcome.failure()).isEqualTo("Error: too many redirects");
        assertThat(requests.get()).isEqualTo(6);
    }

    @Test
    void aFetchTakenBackOpensNoConnection() throws IOException, URISyntaxException {
        PageFetch.Outcome outcome = aFetch(true).fetch(base + "/page");

        assertThat(outcome.status()).isEqualTo(PageFetch.Status.TAKEN_BACK);
        assertThat(requests.get()).isZero();
    }

    @Test
    void aFailureIsDescribedInOneFriendlyLine() {
        assertThat(PageFetch.describe(new UnknownHostException("x"))).isEqualTo("the host could not be resolved");
        assertThat(PageFetch.describe(new SocketTimeoutException())).isEqualTo("the request timed out");
        assertThat(PageFetch.describe(new ConnectException())).isEqualTo("the connection was refused");
        assertThat(PageFetch.describe(new URISyntaxException("a b", "bad"))).isEqualTo("the URL is malformed");
        assertThat(PageFetch.describe(new IOException())).isEqualTo("the fetch failed without giving a reason");
        assertThat(PageFetch.describe(new IOException("  short  "))).isEqualTo("short");
        assertThat(PageFetch.describe(new IOException("y".repeat(300))))
                .isEqualTo("y".repeat(200) + "...");
    }
}
