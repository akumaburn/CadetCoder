package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.ConfigStore;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.ui.ActiveThemes;
import com.eonmux.cadetcoder.ui.TuiThemes;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The {@code theme} actions that put a theme in force: what they change, what they write, and what
 * they say about it.
 */
public class ThemeSelectionTest {

    private Configuration     config;
    private ConfigStore       manager;
    private ActiveThemes      themes;
    private TestOutputCapture output;

    @Before
    public void setUp() {
        TestServices services = TestServices.create();
        config = services.settings();
        config.getUi().setColorEnabled(false);
        themes  = services.services().themes();
        manager = mock(ConfigStore.class);
        when(manager.getConfig()).thenReturn(config);

        output = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
    }

    private ThemeSelection selecting(String themeName, boolean save) {
        return new ThemeSelection(new ThemeOptions(themeName, save, false), manager, themes);
    }

    @Test
    public void setWithoutANameAsksForOneAndListsTheChoices() {
        int exitCode = selecting("", false).set();

        assertThat(exitCode).isEqualTo(1);
        assertThat(output.getAllOutput())
                .contains("Theme name is required")
                .contains("Available themes: ");
    }

    @Test
    public void setOfAnUnknownThemeChangesNothing() {
        themes.useShellTheme("monokai");

        int exitCode = selecting("no-such-theme", false).set();

        assertThat(exitCode).isEqualTo(1);
        assertThat(output.getAllOutput()).contains("Theme 'no-such-theme' not found");
        assertThat(themes.shellTheme().getName()).isEqualTo("monokai");
    }

    @Test
    public void setForTheSessionPutsTheThemeInForceEverywhereButTheFile() {
        int exitCode = selecting("nord", false).set();

        assertThat(exitCode).isZero();
        assertThat(themes.shellTheme().getName()).isEqualTo("nord");
        assertThat(themes.consoleTheme().getName()).isEqualTo("nord");
        assertThat(config.getUi().getColorTheme()).isEqualTo("nord");
        assertThat(output.getAllOutput())
                .contains("Applied theme: nord")
                .contains("Theme applied for this session only");
        verify(manager, never()).saveConfig();
    }

    @Test
    public void setWithSaveSaysSoWhenTheFileIsWritten() {
        when(manager.saveConfig()).thenReturn(true);

        selecting("dracula", true).set();

        assertThat(output.getAllOutput()).contains("Theme saved to configuration");
        assertThat(config.getUi().getColorTheme()).isEqualTo("dracula");
    }

    @Test
    public void setWithSaveSaysSoWhenTheFileIsNotWritten() {
        when(manager.saveConfig()).thenReturn(false);

        int exitCode = selecting("dracula", true).set();

        assertThat(exitCode).isZero();
        assertThat(output.getAllOutput())
                .contains("Theme applied but not saved to configuration")
                .doesNotContain("Theme saved to configuration");
    }

    @Test
    public void resetPutsTheDefaultThemeInForce() {
        themes.useShellTheme("nord");

        int exitCode = selecting("", false).reset();

        assertThat(exitCode).isZero();
        assertThat(themes.shellTheme().getName())
                .isEqualTo(TuiThemes.DEFAULT_THEME);
        assertThat(config.getUi().getColorTheme()).isEqualTo(TuiThemes.DEFAULT_THEME);
        assertThat(output.getAllOutput())
                .contains("Reset to default theme: " + TuiThemes.DEFAULT_THEME);
    }

    @Test
    public void resetWithSaveSaysSoWhenTheFileIsNotWritten() {
        when(manager.saveConfig()).thenReturn(false);

        selecting("", true).reset();

        assertThat(output.getAllOutput())
                .contains("Theme reset but not saved to configuration")
                .doesNotContain("Reset to default theme: ");
    }

    @Test
    public void previewOfOneThemeLeavesTheConsoleThemeAsItWas() {
        themes.useConsoleTheme("monokai");

        int exitCode = selecting("nord", false).preview();

        assertThat(exitCode).isZero();
        assertThat(output.getAllOutput()).contains("Theme Preview: nord");
        assertThat(themes.consoleTheme().getName()).isEqualTo("monokai");
    }

    @Test
    public void previewOfEveryThemeHeadsEachOneAndLeavesTheConsoleThemeAsItWas() {
        themes.useConsoleTheme("dracula");

        int exitCode = selecting("", false).preview();

        assertThat(exitCode).isZero();
        assertThat(output.getAllOutput()).contains("TUI Theme Previews").contains("Theme: nord");
        assertThat(themes.consoleTheme().getName()).isEqualTo("dracula");
    }

    @Test
    public void previewOfAnUnknownThemeIsRefused() {
        int exitCode = selecting("no-such-theme", false).preview();

        assertThat(exitCode).isEqualTo(1);
        assertThat(output.getAllOutput()).contains("Theme 'no-such-theme' not found");
    }
}
