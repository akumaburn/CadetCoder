package com.eonmux.cadetcoder.ai.providers;

import com.eonmux.cadetcoder.net.AuthScheme;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The headers a gateway that routes by conversation is sent.
 *
 * <p><b>The defect</b>: OpenCode Go refused every completion with HTTP 400 {@code MissingSessionID}
 * -- "Request is missing x-opencode-session and cannot be routed efficiently". Its contract with a
 * client is: carry a stable session id per conversation, under the names its client sends them,
 * and name yourself in the user agent rather than letting the HTTP library name you. CadetCoder
 * already has the id -- it is the session -- and the connector was registered without either.</p>
 *
 * <p><b>What is locked here</b>: that a connector declaring session headers sends each of them
 * with the current session's id, that one which declares none sends none, that the id is the
 * session's own and stable across the requests of a run, that one declaring them but put in no
 * session refuses to build a request its gateway would refuse, and that a client user agent is
 * named without overwriting a connector that named its own.</p>
 */
public class AGatewayThatRoutesByConversationIsSentTheSessionTest {

    /** The four names OpenCode's own client sends the conversation id under. */
    private static final List<String> OPENCODE_SESSION_HEADERS = List.of(
            "x-opencode-session", "x-opencode-session-id",
            "x-session-affinity", "X-Session-Id");

    /** The id of the session the run's services opened, which the headers name. */
    private final Supplier<String> session = TestServices.create().conversationSession().sessionId();

    private static ProviderConnector openCodeGo() {
        return ProviderConnector.builder("opencode-go", "OpenCode Go")
                .env(List.of("OPENCODE_API_KEY"))
                .baseUrl("https://opencode.ai/inference/go/openai/v1").auth(AuthScheme.BEARER)
                .protocol(ConnectorProtocol.OPENAI_CHAT).build().withSessionHeaders(OPENCODE_SESSION_HEADERS);
    }

    @Test
    public void aConnectorDeclaringTheHeadersSendsEachWithTheSessionsOwnId() {
        ProviderConnector connector = openCodeGo().inSession(session);

        Map<String, String> headers = connector.headersFor(RetentionPreference.PROVIDER_DEFAULT);

        String id = session.get();
        assertThat(id).as("the session has an id to send").isNotBlank();
        for (String headerName : OPENCODE_SESSION_HEADERS) {
            assertThat(headers.get(headerName))
                    .as(headerName + " carries the conversation's id, which is what routing and "
                        + "prompt caching key on")
                    .isEqualTo(id);
        }
    }

    @Test
    public void theSessionsIdIsStableAcrossTheRequestsOfARun() {
        ProviderConnector connector = openCodeGo().inSession(session);

        String first  = connector.headersFor(RetentionPreference.PROVIDER_DEFAULT).get("x-opencode-session");
        String second = connector.headersFor(RetentionPreference.PROVIDER_DEFAULT).get("x-opencode-session");

        assertThat(first).isEqualTo(second);
    }

    @Test
    public void aConnectorDeclaringTheHeadersButInNoSessionRefusesToBuildARequest() {
        assertThatThrownBy(() -> openCodeGo().headersFor(RetentionPreference.PROVIDER_DEFAULT))
                .as("a request naming no conversation is one the gateway refuses")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("opencode-go");
    }

    @Test
    public void aConnectorThatDeclaresNoSessionHeadersSendsNone() {
        ProviderConnector anthropic = ProviderConnector.builder("anthropic", "Anthropic")
                .env(List.of("ANTHROPIC_API_KEY"))
                .baseUrl("https://api.anthropic.com/v1").auth(AuthScheme.X_API_KEY)
                .protocol(ConnectorProtocol.ANTHROPIC_MESSAGES).build();

        assertThat(anthropic.getSessionHeaderNames()).isEmpty();
        assertThat(anthropic.headersFor(RetentionPreference.PROVIDER_DEFAULT))
                .doesNotContainKeys(OPENCODE_SESSION_HEADERS.toArray(String[]::new));
    }

    @Test
    public void theClientNamesItselfRatherThanTheHttpLibrary() {
        ProviderConnector connector = ProviderConnector.builder("opencode-go", "OpenCode Go")
                .env(List.of("OPENCODE_API_KEY"))
                .baseUrl("https://opencode.ai/inference/go/openai/v1").auth(AuthScheme.BEARER)
                .protocol(ConnectorProtocol.OPENAI_CHAT).build();

        assertThat(connector.headersFor(RetentionPreference.PROVIDER_DEFAULT))
                .containsEntry("User-Agent", "CadetCoder/"
                               + com.eonmux.cadetcoder.build.BuildInfo.current().version());
    }

    @Test
    public void aConnectorWithItsOwnUserAgentKeepsIt() {
        ProviderConnector copilot = ProviderConnector.builder("github-copilot", "GitHub Copilot")
                .baseUrl("https://api.githubcopilot.com").auth(AuthScheme.BEARER)
                .protocol(ConnectorProtocol.OPENAI_CHAT)
                .headers(Map.of("Editor-Version", "CadetCoder/1.0",
                                "Copilot-Integration-Id", "vscode-chat",
                                "User-Agent", "CopilotAgent/9.9"))
                .build();

        assertThat(copilot.headersFor(RetentionPreference.PROVIDER_DEFAULT))
                .containsEntry("User-Agent", "CopilotAgent/9.9");
    }

    @Test
    public void theRegisteredGatewaysDeclareTheHeaders() {
        ProviderRegistry registry = new ProviderRegistry();

        assertThat(registry.get("opencode-go").getSessionHeaderNames())
                .as("Go refuses a request that names no conversation")
                .containsExactlyElementsOf(OPENCODE_SESSION_HEADERS);
        assertThat(registry.get("opencode").getSessionHeaderNames())
                .as("Zen speaks the same client contract")
                .containsExactlyElementsOf(OPENCODE_SESSION_HEADERS);
        assertThat(registry.get("openai").getSessionHeaderNames())
                .as("OpenAI's own API asks for no session id, and is sent none")
                .isEmpty();
    }
}
