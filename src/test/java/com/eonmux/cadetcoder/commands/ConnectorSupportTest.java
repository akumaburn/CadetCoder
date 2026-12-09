package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.providers.ProviderConnector;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for the pure connector helpers: {@link ConnectorCredentials#maskKey} and
 * {@link ProviderChoice#resolveProviderChoice}.
 * Interactive prompts and persistence are exercised via {@link LoginCommandTest} and
 * {@link ModelsCommandTest}.
 */
public class ConnectorSupportTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private TestOutputCapture outputCapture;
    private String            originalUserHome;

    @Before
    public void setUp() throws Exception {
        outputCapture = new TestOutputCapture();
        outputCapture.startCapture();

        originalUserHome = System.getProperty("user.home");
        System.setProperty("user.home", tempFolder.getRoot().getAbsolutePath());
    }

    @After
    public void tearDown() {
        outputCapture.stopCapture();
        // user.home is process-wide: left pointing here, every later test in the fork would keep
        // its files in this folder after it has been deleted, outside the build directory.
        System.setProperty("user.home", originalUserHome);
    }

    /** Every connector, as the connector and model commands are handed them. */
    private List<ProviderConnector> connectors() {
        TestServices services = TestServices.create(tempFolder.getRoot().toPath());
        return services.providers().support().connectors();
    }

    @Test
    public void maskKey_handlesNullAndBlank() {
        assertThat(ConnectorCredentials.maskKey(null)).isEqualTo("(none)");
        assertThat(ConnectorCredentials.maskKey("")).isEqualTo("(none)");
        assertThat(ConnectorCredentials.maskKey("   ")).isEqualTo("(none)");
    }

    @Test
    public void maskKey_shortKeyFullyMasked() {
        assertThat(ConnectorCredentials.maskKey("short")).isEqualTo("****");
        assertThat(ConnectorCredentials.maskKey("12345678")).isEqualTo("****");
    }

    @Test
    public void maskKey_longKeyRevealsPrefixAndSuffixOnly() {
        String masked = ConnectorCredentials.maskKey("sk-abcdefghijklmnop");
        assertThat(masked).startsWith("sk-a");
        assertThat(masked).endsWith("mnop");
        assertThat(masked).contains("...");
        assertThat(masked).doesNotContain("efghijkl");
    }

    @Test
    public void connectors_includeWellKnownProviders() {
        List<ProviderConnector> all = connectors();
        assertThat(all).isNotEmpty();
        assertThat(all).extracting(ProviderConnector::getId)
                .contains("anthropic", "openai", "github-copilot", "local");
    }

    @Test
    public void resolveProviderChoice_byNumber() {
        List<ProviderConnector> all = connectors();
        ProviderConnector first = ProviderChoice.resolveProviderChoice(all, "1");
        assertThat(first).isNotNull();
        assertThat(first.getId()).isEqualTo(all.get(0).getId());
    }

    @Test
    public void resolveProviderChoice_byId() {
        List<ProviderConnector> all = connectors();
        ProviderConnector byId = ProviderChoice.resolveProviderChoice(all, "anthropic");
        assertThat(byId).isNotNull();
        assertThat(byId.getId()).isEqualTo("anthropic");
    }

    @Test
    public void resolveProviderChoice_blankReturnsNull() {
        List<ProviderConnector> all = connectors();
        assertThat(ProviderChoice.resolveProviderChoice(all, "")).isNull();
        assertThat(ProviderChoice.resolveProviderChoice(all, "   ")).isNull();
        assertThat(ProviderChoice.resolveProviderChoice(all, null)).isNull();
    }

    @Test
    public void resolveProviderChoice_outOfRangeReturnsNull() {
        List<ProviderConnector> all = connectors();
        assertThat(ProviderChoice.resolveProviderChoice(all, "0")).isNull();
        assertThat(ProviderChoice.resolveProviderChoice(all, "9999")).isNull();
    }

    @Test
    public void resolveProviderChoice_unknownIdReturnsNull() {
        List<ProviderConnector> all = connectors();
        assertThat(ProviderChoice.resolveProviderChoice(all, "not-a-provider")).isNull();
    }
}
