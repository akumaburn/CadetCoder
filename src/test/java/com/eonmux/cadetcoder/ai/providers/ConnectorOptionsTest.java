package com.eonmux.cadetcoder.ai.providers;

import org.junit.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a connector reads from the options the user set for its provider.
 *
 * <p>Only cases an option settles are checked: where no option is given, some of these fall back
 * to the environment, and a test that read it would depend on the machine it runs on.</p>
 */
public class ConnectorOptionsTest {

    @Test
    public void aBaseUrlTheUserSetWinsOverEveryOther() {
        ConnectorOptions options = ConnectorOptions.of(Map.of("baseURL", "https://mine.example/v1"));

        String base = options.baseUrlOr("https://protocol.example", "https://default.example");

        assertThat(base).isEqualTo("https://mine.example/v1");
    }

    @Test
    public void theProtocolsBaseWinsOverTheDefaultWhenNoneIsSet() {
        ConnectorOptions options = ConnectorOptions.of(Map.of("baseURL", "  "));

        String base = options.baseUrlOr("https://protocol.example", "https://default.example");

        assertThat(base).isEqualTo("https://protocol.example");
    }

    @Test
    public void noOptionsAtAllLeavesTheDefault() {
        ConnectorOptions options = ConnectorOptions.of(null);

        String base = options.baseUrlOr(null, "https://default.example");

        assertThat(base).isEqualTo("https://default.example");
    }

    @Test
    public void aRegionTheUserSetIsTheRegionBedrockIsAskedIn() {
        ConnectorOptions options = ConnectorOptions.of(Map.of("region", "eu-west-2"));

        assertThat(options.bedrockRegion()).isEqualTo("eu-west-2");
    }

    @Test
    public void azureIsReachedThroughTheResourceItNames() {
        ConnectorOptions options = ConnectorOptions.of(Map.of("resourceName", "acme"));

        String base = options.openAiChatBase("azure", null);

        assertThat(base).isEqualTo("https://acme.openai.azure.com/openai/v1");
    }

    @Test
    public void azureWithoutAResourceHasNoBase() {
        ConnectorOptions options = ConnectorOptions.of(Map.of());

        assertThat(options.openAiChatBase("azure", null)).isNull();
    }

    @Test
    public void aBaseAlreadyResolvedIsNotRebuilt() {
        ConnectorOptions options = ConnectorOptions.of(Map.of("resourceName", "acme"));

        String base = options.openAiChatBase("azure", "https://given.example/v1");

        assertThat(base).isEqualTo("https://given.example/v1");
    }

    @Test
    public void cloudflaresGatewayIsReachedThroughTheAccountAndGatewayItNames() {
        ConnectorOptions options = ConnectorOptions.of(Map.of("accountId", "acct", "gatewayId", "gw"));

        String base = options.openAiChatBase("cloudflare-ai-gateway", null);

        assertThat(base).isEqualTo("https://gateway.ai.cloudflare.com/v1/acct/gw/compat");
    }

    @Test
    public void cloudflaresWorkersAreReachedThroughTheAccountItNames() {
        ConnectorOptions options = ConnectorOptions.of(Map.of("accountId", "acct"));

        String base = options.openAiChatBase("cloudflare-workers-ai", null);

        assertThat(base).isEqualTo("https://api.cloudflare.com/client/v4/accounts/acct/ai/v1");
    }

    @Test
    public void azureIsAskedForTheApiVersionTheUserSetOrV1() {
        ConnectorOptions chosen   = ConnectorOptions.of(Map.of("apiVersion", "2024-10-21"));
        ConnectorOptions unchosen = ConnectorOptions.of(Map.of());

        assertThat(chosen.openAiChatQuery("azure")).containsExactly(Map.entry("api-version", "2024-10-21"));
        assertThat(unchosen.openAiChatQuery("azure")).containsExactly(Map.entry("api-version", "v1"));
    }

    @Test
    public void noOtherConnectorCarriesAQuery() {
        ConnectorOptions options = ConnectorOptions.of(Map.of("apiVersion", "2024-10-21"));

        assertThat(options.openAiChatQuery("openai")).isEmpty();
    }
}
