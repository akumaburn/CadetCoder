package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.ui.ActiveThemes;
import com.eonmux.cadetcoder.ui.TuiThemes;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** The {@code theme} actions that only report, and never change the theme in force. */
public class ThemeListingTest {

    private Configuration     config;
    private ActiveThemes      themes;
    private TestOutputCapture output;

    @Before
    public void setUp() {
        TestServices services = TestServices.create();
        config = services.settings();
        config.getUi().setColorEnabled(false);
        themes = services.services().themes();

        output = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
    }

    private ThemeListing listing(boolean verbose) {
        return new ThemeListing(new ThemeOptions("", false, verbose), config.getUi(), themes);
    }

    private List<String> printedLinesNaming(String text) {
        return Arrays.stream(output.getStdout().split("\\R"))
                     .filter(line -> line.contains(text))
                     .collect(Collectors.toList());
    }

    @Test
    public void listMarksTheActiveThemeAndNoOther() {
        themes.useShellTheme("nord");

        int exitCode = listing(false).list();

        assertThat(exitCode).isZero();
        assertThat(printedLinesNaming(" active")).hasSize(1);
        assertThat(printedLinesNaming(" active").get(0)).contains("nord");
    }

    @Test
    public void briefListOmitsDescriptions() {
        listing(false).list();

        assertThat(output.getStdout()).doesNotContain("Monokai theme with vibrant colors");
    }

    @Test
    public void verboseListGivesEachThemeItsDescription() {
        listing(true).list();

        assertThat(output.getStdout()).contains("Monokai theme with vibrant colors");
    }

    @Test
    public void listCountsTheThemesAndEndsWithUsage() {
        int themes = TuiThemes.getThemeDescriptions().size();

        listing(false).list();

        assertThat(output.getStdout())
                .contains("Found " + themes + " themes:")
                .contains("cadet theme set <name>");
    }

    @Test
    public void currentSaysWhenTheConfigurationHoldsAnotherTheme() {
        themes.useShellTheme("nord");
        config.getUi().setColorTheme("dracula");

        int exitCode = listing(false).current();

        assertThat(exitCode).isZero();
        assertThat(output.getStdout())
                .contains("Name: nord")
                .contains("Persisted: No")
                .contains("Config theme: dracula");
    }

    @Test
    public void currentSaysWhenTheConfigurationHoldsTheActiveTheme() {
        themes.useShellTheme("nord");
        config.getUi().setColorTheme("nord");

        listing(false).current();

        assertThat(output.getStdout()).contains("Persisted: Yes").doesNotContain("Config theme:");
    }

    @Test
    public void validatePassesTheBuiltInThemes() {
        int exitCode = listing(false).validate();

        assertThat(exitCode).isZero();
        assertThat(output.getStdout())
                .contains("themes are properly configured for TUI usage")
                .doesNotContain("Validated themes:");
    }

    @Test
    public void verboseValidateNamesWhatItChecked() {
        themes.useShellTheme("nord");

        listing(true).validate();

        assertThat(output.getStdout())
                .contains("Validated themes: ")
                .contains("Current theme: nord");
    }
}
