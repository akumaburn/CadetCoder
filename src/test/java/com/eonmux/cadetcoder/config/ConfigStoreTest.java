package com.eonmux.cadetcoder.config;

import com.eonmux.cadetcoder.ui.ConsoleNotices;

import org.junit.*;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;

import static org.assertj.core.api.Assertions.assertThat;

public class ConfigStoreTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private ConfigStore configStore;
    private CadetHome   home;
    private Path        configFile;

    @Before
    public void setUp() {
        home       = new CadetHome(tempFolder.getRoot().toPath().resolve(".config/cadet"));
        configFile = home.configFile();
    }

    private ConfigStore open() {
        return ConfigStore.open(home, new ConsoleNotices());
    }

    @Test
    public void testConfigManager_DefaultConfiguration() {
        configStore = open();
        Configuration config = configStore.getConfig();

        // Test default values
        assertThat(config).isNotNull();
        assertThat(config.getAi()).isNotNull();
        assertThat(config.getAi().getModel()).isEqualTo("o1-mini");
        assertThat(config.getAi().getTemperature()).isEqualTo(0.7f);
        // Zero means no ceiling is asked for. How long an answer needs to be is not knowable
        // before it is written, so nothing guesses one. See net/OutputBudget.
        assertThat(config.getAi().getMaxTokens()).isEqualTo(0);

        assertThat(config.getSecurity()).isNotNull();
        assertThat(config.getSecurity().isReadOnlyMode()).isFalse();
        assertThat(config.getSecurity().isRequireConfirmation()).isTrue();

        assertThat(config.getGit()).isNotNull();
        assertThat(config.getGit().isAutoCommitEnabled()).isFalse();
    }

    @Test
    public void testConfigManager_LoadFromFile() throws Exception {
        // Create config file
        String configJson = """
                            {
                                "ai": {
                                    "model": "custom-model",
                                    "temperature": 0.5,
                                    "maxTokens": 2048,
                                    "apiEndpoint": "https://custom.api.com"
                                },
                                "security": {
                                    "readOnlyMode": true,
                                    "requireConfirmation": false
                                },
                                "git": {
                                    "autoCommitEnabled": false,
                                    "commitMessageTemplate": "Custom: {changeSummary}"
                                }
                            }
                            """;

        // Create config directory and file
        Path configDir = configFile.getParent();
        Files.createDirectories(configDir);
        Files.writeString(configFile, configJson);

        // Get instance - should load from file
        configStore = open();
        Configuration config = configStore.getConfig();

        // Test loaded values
        assertThat(config.getAi().getModel()).isEqualTo("custom-model");
        assertThat(config.getAi().getTemperature()).isEqualTo(0.5f);
        assertThat(config.getAi().getMaxTokens()).isEqualTo(2048);
        assertThat(config.getAi().getApiEndpoint()).isEqualTo("https://custom.api.com");

        assertThat(config.getSecurity().isReadOnlyMode()).isTrue();
        assertThat(config.getSecurity().isRequireConfirmation()).isFalse();

        assertThat(config.getGit().isAutoCommitEnabled()).isFalse();
        assertThat(config.getGit().getCommitMessageTemplate()).isEqualTo("Custom: {changeSummary}");
    }

    @Test
    public void testConfigManager_SaveConfiguration() throws Exception {
        configStore = open();
        Configuration config = configStore.getConfig();

        // Modify configuration
        config.getAi().setModel("modified-model");
        config.getAi().setTemperature(0.9f);
        config.getSecurity().setReadOnlyMode(true);

        // Save
        configStore.saveConfig();

        // Verify file exists
        assertThat(configFile).exists();

        // Open it again, as the next run does
        ConfigStore newManager     = open();
        Configuration reloadedConfig = newManager.getConfig();

        // Verify saved values
        assertThat(reloadedConfig.getAi().getModel()).isEqualTo("modified-model");
        assertThat(reloadedConfig.getAi().getTemperature()).isEqualTo(0.9f);
        assertThat(reloadedConfig.getSecurity().isReadOnlyMode()).isTrue();
    }

    /**
     * A configuration that will not parse must say so.
     *
     * <p>{@code loadConfig} caught the mapping failure and substituted defaults, and the message was
     * gated on {@code !initializing} -- which is false for the whole of the constructor, the only
     * place the first load ever happens. So every setting the user had saved was silently discarded
     * on every run, and the only evidence was the tool behaving as though nothing was configured.</p>
     */
    @Test
    public void testConfigManager_UnparseableConfigIsReportedRatherThanSilentlyDiscarded()
            throws Exception {
        java.nio.file.Files.createDirectories(configFile.getParent());
        java.nio.file.Files.writeString(configFile, "{ not valid json");

        java.util.List<String> output =
                com.eonmux.cadetcoder.ui.OutputCapture.collect(
                        () -> ConfigStore.open(home, new ConsoleNotices()));

        assertThat(String.join("\n", output))
                .as("the user has to be told their settings are not in effect")
                .contains("Failed to load configuration")
                .contains("defaults");
    }

    @Test
    public void testConfigManager_InvalidConfigFile() throws Exception {
        // Create invalid config file
        String invalidJson = """
                             {
                                 "ai": {
                                     "model": 12345,
                                     "temperature": "invalid"
                                 }
                             """;

        Path configDir = configFile.getParent();
        Files.createDirectories(configDir);
        Files.writeString(configFile, invalidJson);

        // Get instance - should fall back to defaults
        configStore = open();
        Configuration config = configStore.getConfig();

        // Should have default values
        assertThat(config.getAi().getModel()).isEqualTo("o1-mini");
        assertThat(config.getAi().getTemperature()).isEqualTo(0.7f);
    }

    @Test
    public void testConfigManager_EmptyConfigFile() throws Exception {
        // Create empty config file
        Path configDir = configFile.getParent();
        Files.createDirectories(configDir);
        Files.writeString(configFile, "{}");

        // Get instance
        configStore = open();
        Configuration config = configStore.getConfig();

        // Should have default values
        assertThat(config.getAi().getModel()).isEqualTo("o1-mini");
        assertThat(config.getSecurity().isReadOnlyMode()).isFalse();
        assertThat(config.getGit().isAutoCommitEnabled()).isFalse();
    }

    @Test
    public void testConfigManager_PartialConfiguration() throws Exception {
        // Create partial config file
        String partialJson = """
                             {
                                 "ai": {
                                     "model": "partial-model"
                                 },
                                 "security": {
                                     "readOnlyMode": true
                                 }
                             }
                             """;

        Path configDir = configFile.getParent();
        Files.createDirectories(configDir);
        Files.writeString(configFile, partialJson);

        // Verify file was written
        assertThat(Files.exists(configFile)).isTrue();
        String content = Files.readString(configFile);
        assertThat(content).contains("partial-model");

        // Get instance
        configStore = open();
        Configuration config = configStore.getConfig();

        // Test mixed values (some from file, some defaults)
        assertThat(config.getAi().getModel()).isEqualTo("partial-model");
        assertThat(config.getAi().getTemperature()).isEqualTo(0.7f); // Field default from Configuration class
        assertThat(config.getSecurity().isReadOnlyMode()).isTrue();
        assertThat(config.getSecurity().isRequireConfirmation()).isTrue(); // Field default from Configuration class
    }

    /**
     * Skips the calling test when the temp folder's filesystem has no POSIX permissions
     * (Windows, and non-POSIX mounts elsewhere) -- there is nothing to assert there.
     */
    private void assumePosixFileSystem() throws Exception {
        Assume.assumeTrue(
                Files.getFileStore(tempFolder.getRoot().toPath())
                     .supportsFileAttributeView(PosixFileAttributeView.class));
    }

    @Test
    public void testConfigManager_SaveConfigRestrictsPermissionsToOwner() throws Exception {
        assumePosixFileSystem();

        configStore = open();
        // The config file stores ai.apiKey / ai.providerApiKeys, so it must never be left at the
        // umask default (typically rw-r--r--), which exposes live API keys to every local account.
        configStore.getConfig().getAi().setApiKey("sk-secret-value");

        assertThat(configStore.saveConfig()).isTrue();

        assertThat(configFile).exists();
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(configFile)))
                .isEqualTo("rw-------");
        // The secret really is in the file the permissions are protecting.
        assertThat(Files.readString(configFile)).contains("sk-secret-value");
    }

    @Test
    public void testConfigManager_LoadRepairsWorldReadableConfig() throws Exception {
        assumePosixFileSystem();

        String configJson = """
                            {
                                "ai": {
                                    "model": "repaired-model",
                                    "apiKey": "sk-existing-secret"
                                }
                            }
                            """;

        Path configDir = configFile.getParent();
        Files.createDirectories(configDir);
        Files.writeString(configFile, configJson);
        // Simulate a config written before permissions were enforced.
        Files.setPosixFilePermissions(configFile, PosixFilePermissions.fromString("rw-r--r--"));

        configStore = open();

        // Loading an existing config repairs its permissions instead of leaving the keys exposed.
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(configFile)))
                .isEqualTo("rw-------");
        // Repairing permissions must not disturb the contents.
        assertThat(configStore.getConfig().getAi().getModel()).isEqualTo("repaired-model");
        assertThat(configStore.getConfig().getAi().getApiKey()).isEqualTo("sk-existing-secret");
    }
}
