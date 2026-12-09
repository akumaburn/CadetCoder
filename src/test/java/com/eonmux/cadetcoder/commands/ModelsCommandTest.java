package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.providers.ProviderConnector;
import com.eonmux.cadetcoder.ai.providers.ProviderRegistry;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.config.CadetHome;
import com.eonmux.cadetcoder.config.ConfigStore;
import com.eonmux.cadetcoder.test.PinnedCatalog;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.ui.ConsoleNotices;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link ModelsCommand}, focusing on the model-configuration verbs
 * ({@code current}, {@code use}, {@code select}). Config writes are isolated to a temp home.
 */
public class ModelsCommandTest {

    /** The id a model listing from a gateway that routes by conversation would carry. */
    private static final Supplier<String> SESSION = () -> "session-under-test";

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private Path              home;
    private TestServices      services;
    private ConfigStore       store;
    private ModelsCommand     modelsCommand;
    private TestOutputCapture outputCapture;
    private String            originalUserHome;

    @Before
    public void setUp() {
        // Process-wide, and outlives this class unless it is put back: surefire runs every test in
        // one reused fork, so whatever is left here is what the next 90-odd classes see.
        originalUserHome = System.getProperty("user.home");
        System.setProperty("user.home", tempFolder.getRoot().getAbsolutePath());

        home          = tempFolder.getRoot().toPath().resolve(".cadet");
        services      = TestServices.create(home);
        store         = services.services().config();
        modelsCommand = services.command(ModelsCommand.class);
        outputCapture = new TestOutputCapture();
        outputCapture.startCapture();
    }

    @After
    public void tearDown() {
        outputCapture.stopCapture();
        if (originalUserHome != null) {
            System.setProperty("user.home", originalUserHome);
        }
    }

    @Test
    public void getDescriptionAndUsageMentionConfiguration() {
        assertThat(modelsCommand.getDescription()).contains("configure the active model");
        assertThat(modelsCommand.getUsage()).contains("select");
        assertThat(modelsCommand.getUsage()).contains("use <provider>");
    }

    @Test
    public void providers_listsConnectors() {
        int exitCode = modelsCommand.execute(new String[] {"providers"});
        assertThat(exitCode).isEqualTo(0);
        assertThat(outputCapture.getAllOutput()).contains("anthropic");
    }

    @Test
    public void current_showsActiveModel() {
        int exitCode = modelsCommand.execute(new String[] {"current"});
        assertThat(exitCode).isEqualTo(0);
        assertThat(outputCapture.getAllOutput()).contains("Active model");
    }

    /**
     * {@code models current} names the input window and where the figure came from.
     *
     * <p>The window decides how much of a prompt may be sent. Until it was printed here, the only
     * way to learn it was a request refused for being too large, and the only way to learn where
     * the figure came from was to read the code. A model served through a gateway takes its
     * window from the catalog at large rather than from the provider being called, so the figure
     * is worth being able to check before it costs a run.</p>
     */
    @Test
    public void current_saysWhatTheInputWindowIsAndWhereItCameFrom() {
        AiConfig ai = store.getConfig().getAi();
        ai.setProvider("anthropic");
        ai.setModel("claude-sonnet-4-5");
        ai.setContextTokens(0);
        // Pinned, because models.dev retires a model and the live catalog then has no entry to
        // name; the window's source is what this test is about.
        PinnedCatalog.pin(services.services().baseDir(), Map.of("anthropic", PinnedCatalog.provider(
                PinnedCatalog.model("claude-sonnet-4-5", 200_000, 64_000))));

        assertThat(modelsCommand.execute(new String[] {"current"})).isEqualTo(0);

        assertThat(outputCapture.getAllOutput())
                .contains("Window:")
                .contains("input tokens")
                .contains("published for anthropic/claude-sonnet-4-5");
    }

    @Test
    public void use_unknownProvider_returnsError() {
        int exitCode = modelsCommand.execute(new String[] {"use", "not-a-provider"});
        assertThat(exitCode).isEqualTo(1);
        assertThat(outputCapture.getAllOutput()).contains("Unknown provider: not-a-provider");
    }

    @Test
    public void use_missingProvider_returnsUsageError() {
        int exitCode = modelsCommand.execute(new String[] {"use"});
        assertThat(exitCode).isEqualTo(1);
        assertThat(outputCapture.getAllOutput())
                .contains("Which provider should I use?")
                .contains("Usage: cadet models use <provider> [model]");
    }

    @Test
    public void use_setsActiveProviderAndModel() {
        int exitCode = modelsCommand.execute(new String[] {"use", "local", "llama-test"});

        assertThat(exitCode).isEqualTo(0);
        assertThat(outputCapture.getAllOutput()).contains("Active model set to local/llama-test");

        AiConfig ai = store.getConfig().getAi();
        assertThat(ai.getProvider()).isEqualTo("local");
        assertThat(ai.getModel()).isEqualTo("llama-test");
    }

    @Test
    public void use_keyProviderWithoutCredential_warnsButStillSets() {
        int exitCode = modelsCommand.execute(new String[] {"use", "anthropic", "claude-test"});

        assertThat(exitCode).isEqualTo(0);
        String out = outputCapture.getAllOutput();
        assertThat(out).contains("No credential found for anthropic");
        assertThat(out).contains("Active model set to anthropic/claude-test");
        assertThat(store.getConfig().getAi().getProvider()).isEqualTo("anthropic");
    }

    /**
     * config-models-4: the success confirmation emitted by {@code applyActiveModel} must not
     * disclose the absolute on-disk config path. (The catalog/path message originates in
     * ConfigStore.saveConfig, owned elsewhere; this asserts the command-level message stays
     * path-free.)
     */
    @Test
    public void use_successMessage_doesNotDiscloseConfigPath() {
        modelsCommand.execute(new String[] {"use", "local", "llama-test"});

        String configPath = home.toString();
        // The "Active model set to ..." confirmation line must not embed the config directory.
        for (String line : outputCapture.getAllOutput().split("\\R")) {
            if (line.contains("Active model set to")) {
                assertThat(line).doesNotContain(configPath);
                assertThat(line).doesNotContain("config.json");
            }
        }
    }

    /**
     * config-models-3: when persisting the configuration fails, the command reports an error,
     * suppresses the "active model set" success confirmation, and returns a non-zero exit code.
     */
    @Test
    public void use_whenSaveFails_reportsErrorAndReturnsNonZero() throws Exception {
        // A configuration file whose directory sits under a regular file can never be written, so
        // every save of a store opened on it fails.
        File        blockingFile = tempFolder.newFile("blocking-parent");
        Path        unwritable   = blockingFile.toPath().resolve("nested").resolve("config.json");
        ConfigStore unsaveable   = ConfigStore.openNamed(unwritable,
                                                         new CadetHome(tempFolder.newFolder("home").toPath()),
                                                         new ConsoleNotices());
        ModelsCommand models = new ModelsCommand(new ProviderSettings(
                unsaveable, SESSION, services.directory(), services.completions()));
        int exitCode = models.execute(new String[] {"use", "local", "llama-test"});

        assertThat(exitCode).isEqualTo(1);
        String out = outputCapture.getAllOutput();
        assertThat(out).contains("the active model was not persisted");
        assertThat(out).doesNotContain("Active model set to local/llama-test");
    }

    /**
     * What the connector table says about retention.
     *
     * <h2>Why this is here</h2>
     *
     * <p>{@code ai.zeroDataRetention} is on unless it is turned off, and only a provider offering a
     * way to refuse retention can honour it. With nothing saying which providers those are, a
     * setting that reads as on everywhere would be doing nothing on most of the table -- a privacy
     * guarantee believed rather than held. Four states have to be told apart: the provider cannot
     * promise; it can and was not asked; it was asked and will not retain the request; and it was
     * asked and can only keep the exchange out of stored history, which is a weaker thing and must
     * not be printed as though it were the same one.</p>
     */
    @Test
    public void theTableSaysWhereZeroRetentionActuallyBites() {
        ProviderRegistry registry     = new ProviderRegistry();
        ProviderConnector commandcode = registry.get("commandcode");
        ProviderConnector openrouter  = registry.get("openrouter");
        ProviderConnector openai      = registry.get("openai");
        ProviderConnector xai         = registry.get("xai");

        assertThat(ConnectorTable.retentionLabel(commandcode)).isEqualTo("zero retention");
        assertThat(ConnectorTable.retentionLabel(openrouter)).isEqualTo("zero retention");
        assertThat(ConnectorTable.retentionLabelWhileOff(commandcode)).contains("off");

        // OpenAI has no per-request zero retention: store=false is all a request can say, and
        // calling that "zero retention" would report a guarantee OpenAI never gave.
        assertThat(ConnectorTable.retentionLabel(openai)).isEqualTo("no storage");
        assertThat(ConnectorTable.retentionLabelWhileOff(openai)).contains("off");

        // Nothing to ask of it, so the setting changes nothing either way.
        assertThat(ConnectorTable.retentionLabel(xai)).isEqualTo("provider default");
        assertThat(ConnectorTable.retentionLabelWhileOff(xai)).isEqualTo("provider default");
    }
}
