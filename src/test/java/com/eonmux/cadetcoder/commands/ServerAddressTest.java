package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.providers.ConnectorProtocol;
import com.eonmux.cadetcoder.ai.providers.ProviderConnector;
import com.eonmux.cadetcoder.net.AuthScheme;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Which servers are on this machine, by the host their default address names. */
class ServerAddressTest {

    private static ProviderConnector at(String defaultBaseUrl) {
        return ProviderConnector.builder("local-test", "Local test")
                .env(List.of()).baseUrl(defaultBaseUrl).auth(AuthScheme.BEARER)
                .protocol(ConnectorProtocol.OPENAI_CHAT).headers(Map.of()).build();
    }

    @Test
    void localhostAndEveryLoopbackLiteralAreThisMachine() {
        assertThat(ServerAddress.asksWhere(at("http://localhost:8012/v1"))).isTrue();
        assertThat(ServerAddress.asksWhere(at("http://LOCALHOST:8012/v1"))).isTrue();
        assertThat(ServerAddress.asksWhere(at("http://127.0.0.1:8012/v1"))).isTrue();
        assertThat(ServerAddress.asksWhere(at("http://127.0.0.2:8012/v1"))).isTrue();
        assertThat(ServerAddress.asksWhere(at("http://[::1]:8012/v1"))).isTrue();
    }

    @Test
    void anotherHostOrAnAddressOffThisMachineIsNot() {
        assertThat(ServerAddress.asksWhere(at("https://api.example.com/v1"))).isFalse();
        assertThat(ServerAddress.asksWhere(at("http://192.168.1.20:8080/v1"))).isFalse();
        assertThat(ServerAddress.asksWhere(at("http://[fe80::1]:8080/v1"))).isFalse();
        assertThat(ServerAddress.asksWhere(at("http://127.0.0.1.example.com/v1"))).isFalse();
    }

    @Test
    void aConnectorWithoutAnAddressIsNot() {
        assertThat(ServerAddress.asksWhere(null)).isFalse();
        assertThat(ServerAddress.asksWhere(at(null))).isFalse();
        assertThat(ServerAddress.asksWhere(at("http://bad host/v1"))).isFalse();
    }
}
