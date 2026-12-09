package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.ai.catalog.ModelCatalog;
import com.eonmux.cadetcoder.ai.providers.ConnectorProtocol;
import com.eonmux.cadetcoder.ai.providers.ProviderConnector;
import com.eonmux.cadetcoder.ai.providers.ProviderRegistry;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.net.AuthScheme;
import com.eonmux.cadetcoder.net.LLMAuthException;
import com.eonmux.cadetcoder.net.RetryPolicy;
import com.eonmux.cadetcoder.testing.TestClock;
import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A failure reached through a connector client names the provider the user configured rather than
 * whatever host the endpoint happens to resolve to: the connector hands its id to every wire it
 * builds, and the client is what the rest of the program sees fail.
 */
public class ConnectorAIClientTest {

    /** Where the catalogue the client's image channel reads would keep its copy of models.dev. */
    @Rule
    public final TemporaryFolder baseDir = new TemporaryFolder();

    private HttpServer server;
    private int        port;

    @Before
    public void setUp() throws Exception {
        System.setProperty(RetryPolicy.BASE_DELAY_MS_PROPERTY, "1");
        System.setProperty(RetryPolicy.MAX_DELAY_MS_PROPERTY, "5");
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            try (InputStream in = exchange.getRequestBody()) {
                in.readAllBytes();
            }
            byte[] out = "{\"error\":{\"message\":\"no access\"}}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(403, out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
        port = server.getAddress().getPort();
    }

    @After
    public void tearDown() {
        System.clearProperty(RetryPolicy.BASE_DELAY_MS_PROPERTY);
        System.clearProperty(RetryPolicy.MAX_DELAY_MS_PROPERTY);
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    public void providerFailureNamesTheConfiguredConnectorNotTheEndpointHost() {
        ProviderConnector connector = ProviderConnector.builder("opencode-go", "OpenCode Go")
                .baseUrl("http://localhost:" + port + "/v1").auth(AuthScheme.BEARER)
                .protocol(ConnectorProtocol.OPENAI_CHAT).headers(Map.of()).build()
                .onClock(TestClock.standing());
        ConnectorAIClient client = new ConnectorAIClient(
                connector, "deepseek-v4-flash",
                connector.createBackend("deepseek-v4-flash", "key", Map.of()),
                new ImageChannel(new ModelCatalog(baseDir.getRoot().toPath(), new ProviderRegistry(),
                                                  TestClock.standing())));

        assertThatThrownBy(() -> client.complete(new PromptData("sys", "hi"), new HashMap<>()))
                .isInstanceOf(LLMAuthException.class)
                .hasMessageContaining("provider 'opencode-go'")
                .hasMessageContaining("HTTP 403")
                .hasMessageContaining("no access");
    }
}
