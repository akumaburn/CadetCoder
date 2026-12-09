package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.ai.catalog.ModelCatalog;
import com.eonmux.cadetcoder.ai.providers.ProviderRegistry;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.config.UiConfig;
import com.eonmux.cadetcoder.net.BackendLink;
import com.eonmux.cadetcoder.net.LLMException;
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
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The legacy API client, against endpoints served on this machine.
 *
 * <p>The client probes its endpoints when it is built and posts to the one that answered, so each
 * test serves the endpoints it needs on loopback and the client is given the client every provider
 * call shares to reach them.</p>
 */
public class APIClientTest {

    private static final String A_COMPLETION =
            "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"Generated response\"}}]}";

    private APIClient         client;
    private TestOutputCapture outputCapture;
    private HttpServer        server;
    private String            base;

    /** The bodies of the completion requests the local endpoint was sent, in order. */
    private final List<String> asked = new CopyOnWriteArrayList<>();

    /** Where the catalogue the client's image channel reads would keep its copy of models.dev. */
    @TempDir
    Path baseDir;

    @BeforeEach
    void setUp() throws IOException {
        outputCapture = new TestOutputCapture();
        server        = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
        outputCapture.restore();
    }

    /** @return which images the client's endpoint can be sent, as the catalogue says */
    private ImageChannel images() {
        return new ImageChannel(new ModelCatalog(() -> baseDir, new ProviderRegistry(),
                                                 TestClock.standing()));
    }

    /** Serves {@code path} with one status and body, whatever it is asked. */
    private void serve(String path, int status, String body) {
        server.createContext(path, exchange -> answer(exchange, status, body));
    }

    /** Serves the local endpoint's completions, keeping each request's body. */
    private void serveCompletions(int status, String body) {
        server.createContext("/v1/chat/completions", exchange -> {
            asked.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            answer(exchange, status, body);
        });
    }

    private static void answer(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    /** Settings that name the served local endpoint, a model on it, and a key. */
    private AiConfig localSettings(String model) {
        AiConfig ai = new AiConfig();
        ai.setLocalEndpoint(base);
        ai.setLocalModel(model);
        ai.setApiKey("test-key");
        return ai;
    }

    private APIClient clientOver(AiConfig ai) {
        ClientSettings settings = new ClientSettings(ai, new UiConfig(), () -> baseDir, () -> "session");
        return new APIClient(settings, images(), BackendLink.shared(TestClock.standing()),
                             ManualTicker.standing());
    }

    /**
     * A loopback URL that nothing answers on.
     *
     * <p>The availability check is a real request. The test used to name {@code localhost:8080},
     * and on a machine where anything listens there the client was available and the test failed.
     * A port just released by the system has no listener.</p>
     */
    private static String anEndpointNothingListensOn() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return "http://127.0.0.1:" + socket.getLocalPort();
        }
    }

    @Test
    void anEndpointThatAnswersItsHealthCheckIsAvailable() {
        serve("/health", 200, "ok");

        client = clientOver(localSettings("local-model"));

        assertThat(client.isAvailable()).isTrue();
        assertThat(client.getModelName()).isEqualTo("local-model");
    }

    @Test
    void testComplete_Success() {
        serve("/health", 200, "ok");
        serveCompletions(200, A_COMPLETION);
        AiConfig ai = localSettings("test-model");
        ai.setTemperature(0.25f);
        ai.setMaxTokens(2048);
        client = clientOver(ai);

        String response = client.complete(new PromptData("System prompt", "User prompt"),
                                          new HashMap<>());

        assertThat(response).isEqualTo("Generated response");
        assertThat(asked).hasSize(1);
        assertThat(asked.get(0))
                .as("what the request did not ask for is filled in from the settings")
                .contains("\"temperature\":0.25")
                .contains("\"max_tokens\":2048")
                .contains("User prompt");
    }

    @Test
    void theCallersSettingsAreLeftAsTheyWereFound() {
        serve("/health", 200, "ok");
        serveCompletions(200, A_COMPLETION);
        client = clientOver(localSettings("test-model"));
        Map<String, Object> context = new HashMap<>();

        client.complete(new PromptData("System prompt", "User prompt"), context);

        assertThat(context).isEmpty();
    }

    @Test
    void testComplete_NotAvailable() throws Exception {
        AiConfig ai = localSettings("test-model");
        ai.setLocalEndpoint(anEndpointNothingListensOn());
        ai.setApiEndpoint(anEndpointNothingListensOn());
        client = clientOver(ai);

        PromptData          promptData = new PromptData("System prompt", "User prompt");
        Map<String, Object> context    = new HashMap<>();

        assertThat(client.isAvailable()).isFalse();
        assertThatThrownBy(() -> client.complete(promptData, context))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("API client is not available");
    }

    @Test
    void testComplete_ExceptionFromBackend() {
        serve("/health", 200, "ok");
        serveCompletions(401, "{\"error\":{\"message\":\"Incorrect API key provided\"}}");
        client = clientOver(localSettings("test-model"));

        PromptData          promptData = new PromptData("System prompt", "User prompt");
        Map<String, Object> context    = new HashMap<>();

        assertThatThrownBy(() -> client.complete(promptData, context))
                .isInstanceOfSatisfying(LLMException.class, refused ->
                        assertThat(refused.getKind()).isEqualTo(LLMException.Kind.AUTH));
    }

    @Test
    void anEndpointThatDoesNotAnswerItsHealthCheckIsLeftForTheApiEndpoint() {
        // The local endpoint is up but has no health check; the API endpoint, under its own
        // path on the same server, has one.
        serve("/health", 404, "not here");
        serve("/api/health", 200, "ok");
        AiConfig ai = localSettings("test-model");
        ai.setApiEndpoint(base + "/api");
        ai.setModel("gpt-3.5");

        client = clientOver(ai);

        // The fallback is asserted by WHERE it ended up, not by the narration it used to print.
        // Which endpoint this client settled on is internal bookkeeping; the user asked a
        // question, not for a tour of the selection algorithm.
        // The local model is "test-model" and the API model is "gpt-3.5", so the model this
        // client ended up on is what says which endpoint it settled for.
        assertThat(client.isAvailable()).isTrue();
        assertThat(client.getModelName()).isEqualTo("gpt-3.5");
        assertThat(outputCapture.getOutput()).doesNotContain("falling back");
    }
}
