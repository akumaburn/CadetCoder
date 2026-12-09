package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.ai.catalog.ModelCatalog;
import com.eonmux.cadetcoder.ai.providers.ProviderRegistry;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.ai.templates.ChatTemplateRegistry;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.config.UiConfig;
import com.eonmux.cadetcoder.net.BackendLink;
import com.eonmux.cadetcoder.net.LLMException;
import com.eonmux.cadetcoder.net.RetryPolicy;
import com.eonmux.cadetcoder.net.WireKnowledge;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestClock;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The client for a local llama-server, against a server on this machine.
 *
 * <p>The client probes the server when it is built and posts to it afterwards, so each test serves
 * what it needs on loopback and the client is given the client every provider call shares to reach
 * it.</p>
 */
public class LocalAIClientTest {

    private static final String A_COMPLETION =
            "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"Generated response\"}}]}";

    private LocalAIClient     client;
    private TestOutputCapture outputCapture;
    private HttpServer        server;
    private String            base;

    /** Where the catalogue the client's image channel reads would keep its copy of models.dev. */
    @TempDir
    Path baseDir;

    @BeforeEach
    void setUp() throws IOException {
        // A refusal is not retried, but a test that goes wrong must not wait out a real backoff.
        System.setProperty(RetryPolicy.MAX_ATTEMPTS_PROPERTY, "2");
        System.setProperty(RetryPolicy.BASE_DELAY_MS_PROPERTY, "1");
        outputCapture = new TestOutputCapture();
        server        = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
        outputCapture.restore();
        System.clearProperty(RetryPolicy.MAX_ATTEMPTS_PROPERTY);
        System.clearProperty(RetryPolicy.BASE_DELAY_MS_PROPERTY);
    }

    /** @return a client over these settings, shaping its requests as the program does */
    private LocalAIClient localClient(AiConfig ai) {
        RequestShaping shaping = new RequestShaping(
                new ChatTemplateRegistry(),
                new ImageChannel(new ModelCatalog(() -> baseDir, new ProviderRegistry(),
                                                  TestClock.standing())),
                WireKnowledge.none());
        ClientSettings settings = new ClientSettings(ai, new UiConfig(), () -> baseDir, () -> "session");
        return new LocalAIClient(settings, shaping, BackendLink.shared(TestClock.standing()),
                                 ManualTicker.standing());
    }

    /** Settings that name a model on the served endpoint. */
    private AiConfig servedModel(String model) {
        AiConfig ai = new AiConfig();
        ai.setLocalEndpoint(base);
        ai.setLocalModel(model);
        return ai;
    }

    /** Serves {@code path} with one status and body, whatever it is asked. */
    private void serve(String path, int status, String body) {
        server.createContext(path, exchange -> answer(exchange, status, body));
    }

    private static void answer(HttpExchange exchange, int status, String body) throws IOException {
        exchange.getRequestBody().readAllBytes();
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    /** A loopback URL whose port was just released by the system, so nothing answers on it. */
    private static String anEndpointNothingListensOn() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return "http://127.0.0.1:" + socket.getLocalPort();
        }
    }

    @Test
    void testConstructor_ServerAvailable() {
        serve("/health", 200, "ok");

        client = localClient(servedModel("llama-model"));

        assertThat(client.isAvailable()).isTrue();
        assertThat(outputCapture.getOutput()).contains("Connected to local llama-server endpoint");
    }

    @Test
    void aServerWithNoHealthCheckIsAskedForItsModelsInstead() {
        serve("/v1/models", 200, "{\"data\":[]}");

        client = localClient(servedModel("llama-model"));

        assertThat(client.isAvailable()).isTrue();
    }

    @Test
    void testConstructor_ServerNotAvailable() throws IOException {
        AiConfig ai = servedModel("llama-model");
        ai.setLocalEndpoint(anEndpointNothingListensOn());

        client = localClient(ai);

        // What matters is that the client reports itself unusable, so selection moves on. It
        // used to also print a warning, and this asserted that: a local endpoint that is not
        // running is the ordinary case for anyone on a hosted provider, so every start warned
        // about a fallback path they never chose. The diagnosis lives in the log now.
        assertThat(client.isAvailable()).isFalse();
        assertThat(outputCapture.getOutput())
                .as("an unreachable local endpoint is not news for the terminal")
                .doesNotContain("Local llama-server not available");
    }

    @Test
    void testComplete_Success() {
        serve("/health", 200, "ok");
        serve("/v1/chat/completions", 200, A_COMPLETION);
        client = localClient(servedModel("llama-model"));

        String response = client.complete(new PromptData("System prompt", "User prompt"),
                                          new HashMap<>());

        assertThat(response).isEqualTo("Generated response");
    }

    @Test
    void testComplete_Exception() {
        serve("/health", 200, "ok");
        serve("/v1/chat/completions", 400, "{\"error\":{\"message\":\"bad request\"}}");
        client = localClient(servedModel("llama-model"));

        PromptData          promptData = new PromptData("System prompt", "User prompt");
        Map<String, Object> context    = new HashMap<>();

        assertThatThrownBy(() -> client.complete(promptData, context))
                .isInstanceOf(LLMException.class);
    }

    @Test
    void testIsAvailable() throws IOException {
        AiConfig ai = servedModel("llama-model");
        ai.setLocalEndpoint(anEndpointNothingListensOn());

        client = localClient(ai);

        // False because nothing answered the probe.
        assertThat(client.isAvailable()).isFalse();
    }

    @Test
    void aClientThatIsNotAvailableIsNotAsked() throws IOException {
        AiConfig ai = servedModel("llama-model");
        ai.setLocalEndpoint(anEndpointNothingListensOn());
        client = localClient(ai);

        PromptData          promptData = new PromptData("System prompt", "User prompt");
        Map<String, Object> context    = new HashMap<>();

        assertThatThrownBy(() -> client.complete(promptData, context))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Local AI model is not available");
    }

    @Test
    void testGetModelName() {
        serve("/health", 200, "ok");

        client = localClient(servedModel("test-model"));

        assertThat(client.getModelName()).isEqualTo("test-model");
    }
}
