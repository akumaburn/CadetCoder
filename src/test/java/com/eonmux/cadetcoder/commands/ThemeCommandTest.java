package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.ui.ActiveThemes;
import org.junit.*;

import static org.assertj.core.api.Assertions.assertThat;

public class ThemeCommandTest {

    private ActiveThemes      themes;
    private ThemeCommand      themeCommand;
    private TestOutputCapture outputCapture;

    @Before
    public void setUp() {
        TestServices services = TestServices.create();
        themes        = services.services().themes();
        themeCommand  = new ThemeCommand(services.services().config(), themes);
        outputCapture = new TestOutputCapture();
        outputCapture.startCapture();
    }

    @After
    public void tearDown() {
        outputCapture.stopCapture();
    }

    @Test
    public void testThemeList() {
        // Execute list command
        int exitCode = themeCommand.execute(new String[] {"list"});

        // Verify
        assertThat(exitCode).isEqualTo(0);
        String output = outputCapture.getStdout();

        // Should list all themes
        assertThat(output).contains("Available TUI Themes");
        assertThat(output).contains("default");
        assertThat(output).contains("solarized-dark");
        assertThat(output).contains("solarized-light");
        assertThat(output).contains("monokai");
        assertThat(output).contains("dracula");
        assertThat(output).contains("nord");
        assertThat(output).contains("gruvbox-dark");
        assertThat(output).contains("one-dark");
        assertThat(output).contains("matrix");

        // Should mark the active theme
        assertThat(output).contains("★ active");
        // ... and no row should carry padding past its last visible character.
        for (String line : output.split("\\R")) {
            assertThat(line).isEqualTo(line.stripTrailing());
        }
    }

    @Test
    public void testThemeSet() {
        // Execute set command
        int exitCode = themeCommand.execute(new String[] {"set", "nord"});

        // Verify
        assertThat(exitCode).isEqualTo(0);
        String output = outputCapture.getStdout();
        assertThat(output).contains("Applied theme: nord");
        assertThat(themes.shellTheme().getName()).isEqualTo("nord");
    }

    @Test
    public void testThemeSetInvalid() {
        // Execute set with invalid theme
        int exitCode = themeCommand.execute(new String[] {"set", "nonexistent"});

        // Verify
        assertThat(exitCode).isEqualTo(1);
        String output = outputCapture.getAllOutput();
        assertThat(output).contains("Theme 'nonexistent' not found");
    }

    @Test
    public void testThemeCurrent() {
        // Set a known theme first
        themes.useShellTheme("monokai");

        // Execute current command
        int exitCode = themeCommand.execute(new String[] {"current"});

        // Verify
        assertThat(exitCode).isEqualTo(0);
        String output = outputCapture.getStdout();
        assertThat(output).contains("Current TUI Theme");
        assertThat(output).contains("Name: monokai");
        assertThat(output).contains("Monokai theme with vibrant colors");
    }

    @Test
    public void testPreviewNamedThemeIsReadOnly() {
        // Establish a known active console theme before previewing a different one.
        themes.useConsoleTheme("monokai");

        int exitCode = themeCommand.execute(new String[] {"preview", "nord"});

        assertThat(exitCode).isEqualTo(0);
        // 'preview' must not permanently change the active console theme.
        assertThat(themes.consoleTheme().getName()).isEqualTo("monokai");
    }

    @Test
    public void testPreviewAllThemesIsReadOnly() {
        // Establish a known active console theme before previewing every theme.
        themes.useConsoleTheme("dracula");

        int exitCode = themeCommand.execute(new String[] {"preview"});

        assertThat(exitCode).isEqualTo(0);
        // After previewing all themes, the original active theme must be restored.
        assertThat(themes.consoleTheme().getName()).isEqualTo("dracula");
    }

    @Test
    public void testInvalidAction() {
        // Execute invalid action
        int exitCode = themeCommand.execute(new String[] {"invalid"});

        // Verify
        assertThat(exitCode).isEqualTo(1);
        String output = outputCapture.getAllOutput();
        assertThat(output).contains("Unknown action: invalid");
        assertThat(output).contains("Actions:");
    }

    @Test
    public void testDefaultAction() {
        // Execute without action (should default to list)
        int exitCode = themeCommand.execute(new String[] {});

        // Verify
        assertThat(exitCode).isEqualTo(0);
        String output = outputCapture.getStdout();
        assertThat(output).contains("Available TUI Themes");
    }
}