package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.ai.catalog.ModelCatalog;
import com.eonmux.cadetcoder.ai.providers.ProviderRegistry;
import com.eonmux.cadetcoder.ai.templates.ChatTemplateRegistry;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.config.UiConfig;
import com.eonmux.cadetcoder.net.WireKnowledge;
import com.eonmux.cadetcoder.testing.TestClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The program's own clients, built over the run's settings.
 *
 * <p>Both clients probe their endpoints when they are built, so both endpoints are pointed at a
 * port on this machine that nothing listens on: the probes are refused at once, and nothing leaves
 * the machine.</p>
 */
public class DefaultAIClientFactoryTest {

    /** The base directory the clients are built over, which holds the catalogue's copy. */
    @TempDir
    Path baseDir;

    private DefaultAIClientFactory factory;

    @BeforeEach
    void setUp() throws IOException {
        String   unanswered = anEndpointNothingListensOn();
        AiConfig ai         = new AiConfig();
        ai.setLocalEndpoint(unanswered);
        ai.setApiEndpoint(unanswered);
        ClientSettings settings = new ClientSettings(ai, new UiConfig(), () -> baseDir,
                                                     () -> "test-session");
        RequestShaping shaping  = new RequestShaping(
                new ChatTemplateRegistry(),
                new ImageChannel(new ModelCatalog(() -> baseDir, new ProviderRegistry(),
                                                  TestClock.standing())),
                WireKnowledge.none());
        factory = new DefaultAIClientFactory(settings, shaping, TestClock.standing(),
                                             ManualTicker.standing());
    }

    /** A loopback URL whose port was just released by the system, so nothing answers on it. */
    private static String anEndpointNothingListensOn() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return "http://127.0.0.1:" + socket.getLocalPort();
        }
    }

    @Test
    void theLocalClientIsTheOneForTheLocalServer() {
        AIClient client = factory.createLocalAIClient();

        assertThat(client).isInstanceOf(LocalAIClient.class);
        assertThat(client.isAvailable()).as("nothing answered its probe").isFalse();
    }

    @Test
    void theApiClientIsTheOneForTheConfiguredEndpoint() {
        AIClient client = factory.createAPIClient();

        assertThat(client).isInstanceOf(APIClient.class);
        assertThat(client.isAvailable()).as("nothing answered its probe").isFalse();
    }

    @Test
    void eachClientAskedForIsANewOne() {
        assertThat(factory.createLocalAIClient()).isNotSameAs(factory.createLocalAIClient());
        assertThat(factory.createAPIClient()).isNotSameAs(factory.createAPIClient());
    }
}
