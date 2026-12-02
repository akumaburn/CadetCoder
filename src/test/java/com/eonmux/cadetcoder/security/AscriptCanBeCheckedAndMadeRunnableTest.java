package com.eonmux.cadetcoder.security;

import com.eonmux.cadetcoder.config.ConfigManager;
import com.eonmux.cadetcoder.config.Configuration;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mockito.MockedStatic;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * A script that was just written can be checked, made runnable and shown to the safety check.
 *
 * <h2>The defects</h2>
 *
 * <ul>
 *   <li>{@code chmod} was refused by name, so {@code chmod +x scripts/reset.sh} could not run and
 *       the script was left without its execute bit.</li>
 *   <li>{@code bash -n reset.sh} reads the script and runs none of it, and every one was sent to
 *       the safety check as if it ran the script.</li>
 *   <li>{@code RESET_CHECK_ONLY=true bash reset.sh} named no script, so the safety check was not
 *       shown it and refused the line for that reason.</li>
 *   <li>A refused {@code .env} said only "Access to file path not allowed".</li>
 * </ul>
 */
public class AscriptCanBeCheckedAndMadeRunnableTest {

    private static final String SAFE_PATH = "/usr/local/bin:/usr/bin:/bin";

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private ConfigManager mockConfigManager;
    private String        originalWorkingDir;
    private Path          root;

    @Before
    public void setUp() throws Exception {
        mockConfigManager = mock(ConfigManager.class);
        Configuration                config   = mock(Configuration.class);
        Configuration.SecurityConfig security = mock(Configuration.SecurityConfig.class);
        when(mockConfigManager.getConfig()).thenReturn(config);
        when(config.getSecurity()).thenReturn(security);
        when(security.isAllowOutsideProject()).thenReturn(false);
        when(security.isSandboxMode()).thenReturn(false);

        root = tempFolder.getRoot().toPath().toRealPath();
        Files.writeString(root.resolve("reset.sh"), "echo reset\n");
        Files.writeString(root.resolve("tool.py"), "print('tool')\n");
        originalWorkingDir = System.getProperty("user.dir");
        System.setProperty("user.dir", root.toString());
    }

    @After
    public void restoreWorkingDirectory() {
        if (originalWorkingDir != null) {
            System.setProperty("user.dir", originalWorkingDir);
        }
    }

    private <T> T withConfig(java.util.function.Supplier<T> work) {
        try (MockedStatic<ConfigManager> configMock = mockStatic(ConfigManager.class)) {
            configMock.when(ConfigManager::getInstance).thenReturn(mockConfigManager);
            return work.get();
        }
    }

    private SecurityValidator.CommandScreening screen(String command) {
        return withConfig(() -> new SecurityValidator().screenCommand(command));
    }

    @Test
    public void aSyntaxCheckRunsWithoutReview() {
        assertThat(screen("bash -n reset.sh").allowed()).isTrue();
        assertThat(screen("bash -nv reset.sh").allowed()).isTrue();
        assertThat(screen("sh -n " + root.resolve("reset.sh")).allowed()).isTrue();
    }

    @Test
    public void aSyntaxCheckThatAlsoRunsSomethingIsStillScreened() {
        assertThat(screen("bash -nc 'rm -rf /'").allowed()).isFalse();
        assertThat(screen("bash -n -c 'rm -rf /'").allowed()).isFalse();
        assertThat(screen("bash -ni reset.sh").allowed())
                .as("-i starts an interactive shell, which ignores -n").isFalse();
        assertThat(screen("bash -n -i reset.sh").allowed()).isFalse();
        assertThat(screen("bash -n -l reset.sh").allowed()).isFalse();
        assertThat(screen("bash reset.sh -n").allowed())
                .as("an -n after the script is the script's own argument").isFalse();
    }

    @Test
    public void aModeChangeGoesToReviewInsteadOfBeingRefused() {
        SecurityValidator.CommandScreening chmod = screen("chmod +x scripts/reset.sh");

        assertThat(chmod.allowed()).isFalse();
        assertThat(chmod.reconsiderable()).isTrue();
        assertThat(chmod.reason()).contains("chmod");
    }

    @Test
    public void anOwnerChangeIsStillOnlyThePersonsToAllow() {
        SecurityValidator.CommandScreening chown = screen("chown root reset.sh");

        assertThat(chown.allowed()).isFalse();
        assertThat(chown.personOnly()).as("the model does not approve an owner change").isTrue();
    }

    @Test
    public void aScriptRunWithAvariableSetIsNamed() {
        assertThat(ProgramFiles.scriptsOf("RESET_CHECK_ONLY=true bash reset.sh", root, SAFE_PATH))
                .containsExactly(root.resolve("reset.sh"));
        assertThat(ProgramFiles.scriptsOf("A=1 B=2 ./reset.sh", root, SAFE_PATH))
                .containsExactly(root.resolve("reset.sh"));
        assertThat(ProgramFiles.scriptsOf("CHECK_ONLY=1 python3 tool.py", root, SAFE_PATH))
                .containsExactly(root.resolve("tool.py"));
    }

    @Test
    public void aVariableThatChangesWhatRunsNamesNoScript() {
        for (String line : new String[] {"BASH_ENV=other.sh bash reset.sh",
                                         "PATH=/tmp bash reset.sh",
                                         "LD_PRELOAD=x.so bash reset.sh",
                                         "ENV=other.sh sh reset.sh",
                                         "PYTHONWARNINGS=ignore::x.Y python3 tool.py"}) {
            assertThat(ProgramFiles.scriptsOf(line, root, SAFE_PATH)).as(line).isEmpty();
        }
    }

    @Test
    public void aRefusedCredentialFileSaysWhatItIs() throws Exception {
        Files.writeString(root.resolve(".env"), "DB_PASSWORD=x\n");
        Files.writeString(root.resolve("notes.txt"), "notes\n");

        String env   = withConfig(() -> new SecurityValidator()
                .whyFileIsRefused(root.resolve(".env").toString()));
        String notes = withConfig(() -> new SecurityValidator()
                .whyFileIsRefused(root.resolve("notes.txt").toString()));

        assertThat(env).contains("protected credential file").contains("Ask the user");
        assertThat(notes).isNull();
    }
}
