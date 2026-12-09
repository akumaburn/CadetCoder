package com.eonmux.cadetcoder;

import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import picocli.CommandLine;

import static org.assertj.core.api.Assertions.assertThat;

public class ProviderOptionsTest {

    private TestOutputCapture       output;
    private AiConfig  ai;

    @Before
    public void setUp() {
        output = new TestOutputCapture();
        output.startCapture();
        ai = new Configuration().getAi();
    }

    @After
    public void tearDown() {
        output.stopCapture();
    }

    private static ProviderOptions parsed(String... args) {
        ProviderOptions options = new ProviderOptions();
        new CommandLine(options).parseArgs(args);
        return options;
    }

    @Test
    public void nothingGivenChangesNothing() {
        String before = ai.getProvider();

        parsed().applyTo(ai);

        assertThat(ai.getProvider()).isEqualTo(before);
        assertThat(output.getAllOutput()).isEmpty();
    }

    @Test
    public void theProviderAndTemplateGivenAreUsedAndSaidSo() {
        parsed("--provider", "openai", "--chat-template", "chatml").applyTo(ai);

        assertThat(ai.getProvider()).isEqualTo("openai");
        assertThat(ai.getChatTemplate()).isEqualTo("chatml");
        assertThat(output.getAllOutput()).contains("Using AI provider: openai")
                                         .contains("Using chat template: chatml");
    }

    @Test
    public void aKeyIsStoredForTheProviderGivenWithItAndItsExposureIsWarnedOf() {
        parsed("--provider", "openai", "--provider-key", "k-123").applyTo(ai);

        assertThat(ai.getProviderApiKeys()).containsEntry("openai", "k-123");
        assertThat(output.getAllOutput()).contains("--provider-key puts the key in this machine's process list");
    }

    @Test
    public void aKeyAloneIsStoredForTheConfiguredProvider() {
        ai.setProvider("anthropic");

        parsed("--provider-key", "k-456").applyTo(ai);

        assertThat(ai.getProviderApiKeys()).containsEntry("anthropic", "k-456");
    }
}
