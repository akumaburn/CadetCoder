package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.SecurityConfig;
import com.eonmux.cadetcoder.test.StubbedProvider;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.*;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code webfetch} end to end: the real command, fetching from a server on this machine, with the
 * page put to a model that answers with what the test says.
 *
 * <p>Every address here is on loopback, which the outbound screen allows: either the test's own
 * server or a port nothing listens on. Nothing is looked up or fetched off the machine.</p>
 */
public class WebFetchCommandTest {

    private static final String SUMMARY = "This is a summary of the web content.";

    private TestServices      services;
    private SecurityConfig    security;
    private WebFetchCommand   webFetchCommand;
    private TestOutputCapture outputCapture;
    private HttpServer        server;
    private String            base;

    /** A loopback address whose port was just released by the system, so a fetch is refused. */
    private String unanswered;

    @Before
    public void setUp() throws Exception {
        // Set non-interactive mode for tests
        System.setProperty("cadet.interactive", "false");

        // The model that summarises a fetched page; nothing here is sent to a real one.
        services        = TestServices.answeredBy(StubbedProvider.answering(SUMMARY));
        security        = services.settings().getSecurity();
        webFetchCommand = new WebFetchCommand(services.conversation(), security);

        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/page", exchange -> answer(exchange, 200, "hello page"));
        server.createContext("/notfound", exchange -> answer(exchange, 404, "gone"));
        server.createContext("/large", exchange -> answer(
                exchange, 200, "a".repeat(PageFetch.MAX_CONTENT_BYTES + 100)));
        server.start();
        base       = "http://127.0.0.1:" + server.getAddress().getPort();
        unanswered = anAddressNothingListensOn();

        outputCapture = new TestOutputCapture();
        outputCapture.startCapture();

        // Reset output capture after any initialization messages
        outputCapture.reset();
    }

    @After
    public void tearDown() {
        outputCapture.stopCapture();
        server.stop(0);
        System.clearProperty("cadet.interactive");
    }

    private static void answer(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static String anAddressNothingListensOn() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return "http://127.0.0.1:" + socket.getLocalPort();
        }
    }

    @Test
    public void testWebFetch_NoArguments() {
        // Execute without arguments
        int exitCode = webFetchCommand.execute(new String[] {});

        // Verify
        assertThat(exitCode).isEqualTo(1);
        assertThat(outputCapture.getAllOutput()).contains("Usage:");
    }

    @Test
    public void testWebFetch_InvalidURL() {
        // Execute with invalid URL. The direct-args path now normalizes and validates the
        // URL up front (finding 25), so a malformed URL is rejected before the fetch step
        // with clear validation guidance instead of a generic "Failed to fetch".
        int exitCode = webFetchCommand.execute(new String[] {"not a valid url with spaces", "Analyze", "-f"});

        // Verify
        assertThat(exitCode).isEqualTo(1);
        assertThat(outputCapture.getAllOutput()).contains("Invalid URL:");
    }

    @Test
    public void testWebFetch_PlaceholderURLRejected() {
        // A placeholder URL supplied directly is rejected up front (finding 25) with clear
        // guidance, instead of being stored verbatim and failing later with a generic fetch
        // error. example.com is a known placeholder per WebAddress.isPlaceholderURL, and is
        // refused before anything looks it up.
        int exitCode = webFetchCommand.execute(new String[] {"https://example.com", "Analyze", "-f"});

        assertThat(exitCode).isEqualTo(1);
        assertThat(outputCapture.getAllOutput()).contains("placeholder");
    }

    @Test
    public void testWebFetch_ValidURLPassesValidation() {
        // A well-formed, non-placeholder URL passes up-front validation and proceeds to the
        // fetch step (which fails here on a port nothing listens on), confirming valid URLs are
        // unaffected by the direct-args validation (finding 25).
        int exitCode = webFetchCommand.execute(new String[] {unanswered, "Analyze", "-f"});

        assertThat(exitCode).isEqualTo(1);
        assertThat(outputCapture.getAllOutput()).contains("Fetching content from:");
    }

    @Test
    public void testWebFetch_SuccessfulFetch() {
        int exitCode = webFetchCommand.execute(new String[] {base + "/page", "Summarize", "-f"});

        assertThat(exitCode).isEqualTo(0);
        assertThat(outputCapture.getAllOutput())
                .contains("Fetching content from: " + base + "/page")
                .contains("Fetched 10 characters")
                .contains("AI Analysis:")
                .contains(SUMMARY);
    }

    @Test
    public void thePageAndThePromptAreWhatTheModelIsAsked() {
        StubbedProvider model = StubbedProvider.answering(SUMMARY);
        services = TestServices.answeredBy(model);
        WebFetchCommand fetch = new WebFetchCommand(services.conversation(),
                                                    services.settings().getSecurity());

        fetch.execute(new String[] {base + "/page", "What does it say?", "-f"});

        assertThat(model.lastUserPrompt())
                .contains("hello page")
                .contains("What does it say?")
                .contains(base + "/page");
    }

    @Test
    public void testWebFetch_WithTimeout() {
        // Skip the confirmation
        security.setRequireConfirmation(false);
        services.settings().getUi().setVerbosityLevel(1);

        // A port nothing listens on, so the fetch deterministically fails whatever the network.
        int exitCode = webFetchCommand.execute(new String[] {unanswered, "Analyze", "-t", "5"});

        // Verify the fetch failure is handled gracefully
        assertThat(exitCode).isEqualTo(1);
        assertThat(outputCapture.getAllOutput()).contains("Failed to fetch or process:");
    }

    @Test
    public void testWebFetch_WithForceFlag() {
        // Require the confirmation
        security.setRequireConfirmation(true);
        services.settings().getUi().setVerbosityLevel(1);

        // Execute command with force flag (should skip confirmation).
        int exitCode = webFetchCommand.execute(new String[] {base + "/page", "Analyze", "-f"});

        // Should skip confirmation and fetch the page
        assertThat(exitCode).isEqualTo(0);
        assertThat(outputCapture.getAllOutput()).contains("Fetching content from:");
        assertThat(outputCapture.getAllOutput()).doesNotContain("Do you want to continue?");
    }

    @Test
    public void testWebFetch_HttpError() {
        int exitCode = webFetchCommand.execute(new String[] {base + "/notfound", "Analyze", "-f"});

        assertThat(exitCode).isEqualTo(1);
        assertThat(outputCapture.getAllOutput()).contains("HTTP error code: 404");
        assertThat(outputCapture.getAllOutput()).doesNotContain("AI Analysis:");
    }

    @Test
    public void testWebFetch_ContentTruncation() {
        int exitCode = webFetchCommand.execute(new String[] {base + "/large", "Summarize", "-f"});

        assertThat(exitCode).isEqualTo(0);
        assertThat(outputCapture.getAllOutput())
                .contains("Content truncated at " + PageFetch.MAX_CONTENT_BYTES + " bytes")
                .contains("Fetched " + PageFetch.MAX_CONTENT_BYTES + " characters")
                .contains(SUMMARY);
    }

    @Test
    public void testWebFetch_UrlOnly_UsesDefaultPromptNonInteractively() {
        // Skip the confirmation so the URL-only invocation proceeds without a
        // human-owned confirmation prompt.
        security.setRequireConfirmation(false);
        services.settings().getUi().setVerbosityLevel(1);

        // webfetch-1: "webfetch <url>" with no prompt must NOT dead-end waiting for a prompt
        // non-interactively. It falls back to the default prompt and proceeds to the fetch step
        // (which fails here on a port nothing listens on).
        int exitCode = webFetchCommand.execute(new String[] {unanswered});

        assertThat(exitCode).isEqualTo(1);
        assertThat(outputCapture.getAllOutput()).contains("Summarize this page");
        assertThat(outputCapture.getAllOutput()).contains("Fetching content from:");
        assertThat(outputCapture.getAllOutput()).doesNotContain("No prompt provided, cancelled");
    }

    @Test
    public void testWebFetch_NoInitialPromptWhenUrlPresent() {
        // webfetch-1: with a URL present, getInitialPrompt returns null so the executor drives the
        // deterministic step flow instead of round-tripping to the LLM just to obtain a prompt.
        assertThat(webFetchCommand.getInitialPrompt(new String[] {unanswered})).isNull();
        assertThat(webFetchCommand.getInitialPrompt(new String[] {unanswered, "Analyze"})).isNull();
        // With no arguments at all there is still no URL, so a prompt to obtain one is returned.
        assertThat(webFetchCommand.getInitialPrompt(new String[] {})).isNotNull();
    }

    @Test
    public void testWebFetch_FriendlyFailureMessage() {
        // webfetch-5: a failed fetch surfaces a friendly, bounded reason rather than the raw
        // (and potentially noisy/null) exception text, while preserving the stable prefix. Each
        // kind of failure's wording is covered by PageFetchTest; a refused connection is the one
        // that can be caused here without leaving the machine.
        security.setRequireConfirmation(false);
        services.settings().getUi().setVerbosityLevel(1);

        int exitCode = webFetchCommand.execute(new String[] {unanswered, "Analyze", "-f"});

        assertThat(exitCode).isEqualTo(1);
        assertThat(outputCapture.getAllOutput()).contains("Failed to fetch or process:");
        assertThat(outputCapture.getAllOutput()).contains("the connection was refused");
    }

    @Test
    public void testWebFetch_InvalidTimeoutRejected() {
        // webfetch-4: the single unified parser rejects a non-numeric timeout with clear guidance,
        // regardless of which surface (manual/picocli) supplied it.
        int exitCode = webFetchCommand.execute(
                new String[] {unanswered, "Analyze", "-t", "abc", "-f"});

        assertThat(exitCode).isEqualTo(1);
        assertThat(outputCapture.getAllOutput()).contains("Invalid timeout value: abc");
    }

    @Test
    public void testWebFetch_NonPositiveTimeoutRejected() {
        // webfetch-4: a non-positive timeout is rejected up front.
        int exitCode = webFetchCommand.execute(
                new String[] {unanswered, "Analyze", "-t", "0", "-f"});

        assertThat(exitCode).isEqualTo(1);
        assertThat(outputCapture.getAllOutput()).contains("Timeout must be a positive integer");
    }

    @Test
    public void testGetUsage_PromptIsOptional() {
        // webfetch-1: the advertised signature marks the prompt as optional.
        assertThat(webFetchCommand.getUsage()).contains("[<prompt>]");
    }

    @Test
    public void testGetDescription() {
        assertThat(webFetchCommand.getDescription()).isEqualTo("Fetch a web page and answer a question about it");
    }

    @Test
    public void testGetUsage() {
        assertThat(webFetchCommand.getUsage()).contains("webfetch");
        assertThat(webFetchCommand.getUsage()).contains("<url>");
        assertThat(webFetchCommand.getUsage()).contains("<prompt>");
    }
}
