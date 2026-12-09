package com.eonmux.cadetcoder.config;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.eonmux.cadetcoder.security.SecurityValidator;
import com.eonmux.cadetcoder.ui.ConsoleNotices;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code --config <path>} has to be the file that is read and the file that is written.
 *
 * <h2>The defect</h2>
 *
 * <p>{@code --config} was declared on the command line, listed in the README, accepted without
 * complaint -- and read by nothing. The field picocli filled in was never used, so every run
 * silently went on using {@code ~/.cadet/config.json}. A user pointing the tool at a second
 * configuration got the first one, with no error to say so; anyone keeping a separate profile for a
 * project or a sandbox was quietly running against their real settings.</p>
 *
 * <h2>What is locked here</h2>
 *
 * <p>Reading and writing are the same file. Loading from the named path and saving back to the
 * default one is worse than not implementing the option at all: the change appears to have been
 * accepted, and lands where nothing will read it.</p>
 *
 * <p>The named file holds the same API keys as the default one, so the file commands treat it as a
 * credential file wherever it is. The denylist names {@code .cadet/config.json}, and a named file
 * can have any name.</p>
 */
public class TheConfigFileTheUserNamedIsTheOneUsedTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private CadetHome home;

    @Before
    public void setUp() {
        home = new CadetHome(tempFolder.getRoot().toPath().resolve("default-home"));
    }

    /** A configuration file naming a model nothing else would produce. */
    private Path fileNaming(String model) throws Exception {
        Path elsewhere = tempFolder.getRoot().toPath().resolve("elsewhere");
        Files.createDirectories(elsewhere);
        Path file = elsewhere.resolve("config.json");
        Files.writeString(file, "{\"ai\":{\"model\":\"" + model + "\"}}");
        return file;
    }

    @Test
    public void theFileNamedOnTheCommandLineIsWhereSettingsAreReadFrom() throws Exception {
        Path named = fileNaming("a-model-only-this-file-names");

        ConfigStore store = ConfigStore.openNamed(named, home, new ConsoleNotices());

        assertThat(store.getConfig().getAi().getModel()).isEqualTo("a-model-only-this-file-names");
    }

    @Test
    public void theFileNamedOnTheCommandLineIsWhereAChangeIsWrittenBack() throws Exception {
        Path named = fileNaming("a-model-only-this-file-names");
        ConfigStore store = ConfigStore.openNamed(named, home, new ConsoleNotices());

        store.getConfig().getAi().setModel("changed");
        assertThat(store.saveConfig()).isTrue();

        assertThat(Files.readString(named)).contains("changed");
        assertThat(Files.exists(home.configFile()))
                .as("a change accepted here must not land where nothing will read it")
                .isFalse();
    }

    @Test
    public void aConfigFileThatIsNotThereYetIsCreatedWhereItWasAskedFor() throws Exception {
        Path named = tempFolder.getRoot().toPath().resolve("new-profile").resolve("config.json");

        ConfigStore.openNamed(named, home, new ConsoleNotices());

        assertThat(Files.exists(named)).isTrue();
    }

    @Test
    public void theFileNamedOnTheCommandLineIsTreatedAsACredentialFile() throws Exception {
        Path named = fileNaming("a-model-only-this-file-names");
        SecurityConfig security = new Configuration(home).getSecurity();
        assertThat(new SecurityValidator(security).isSensitiveCredentialFile(named.toString()))
                .isFalse();

        ConfigStore       store     = ConfigStore.openNamed(named, home, new ConsoleNotices());
        SecurityValidator validator = new SecurityValidator(store.getConfig().getSecurity(),
                                                            store.namedConfigFile().orElseThrow());

        assertThat(validator.isSensitiveCredentialFile(named.toString())).isTrue();
        assertThat(validator.isSensitiveCredentialFile(named.getParent().resolve("x/../config.json")))
                .isTrue();
        assertThat(validator.commandReferencesCredentialFile("cat " + named)).isTrue();
    }
}
