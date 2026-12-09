package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.ConfigStore;
import com.eonmux.cadetcoder.ui.ActiveThemes;
import com.eonmux.cadetcoder.ui.ColorTheme;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.TuiTheme;
import com.eonmux.cadetcoder.ui.TuiThemes;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The {@code theme} actions that put a theme in force: for good ({@code set}, {@code reset}) or
 * only while a sample is drawn ({@code preview}).
 *
 * <p>A theme is held in two places, the shell's and the console's, both in {@link ActiveThemes},
 * and the configuration in memory says which one the next save writes. Every change here moves
 * all of them together.</p>
 */
final class ThemeSelection {

    private final ThemeOptions options;
    /** The run's configuration, which a saved choice is written to. */
    private final ConfigStore  config;
    /** The themes in force in the run. */
    private final ActiveThemes themes;

    /**
     * @param options the theme named, and whether to save it and show detail
     * @param config  the run's configuration, which a saved choice is written to
     * @param themes  the themes in force in the run
     */
    ThemeSelection(ThemeOptions options, ConfigStore config, ActiveThemes themes) {
        this.options = options;
        this.config  = config;
        this.themes  = themes;
    }

    /**
     * Applies the named theme, and saves it when {@code --save} was given.
     *
     * @return the exit code
     */
    int set() {
        String themeName = options.themeName();
        if (!options.namesATheme()) {
            OutputFormatter.printError("Theme name is required");
            printAvailableThemes();
            return 1;
        }
        if (!isKnownOrExplained(themeName)) {
            return 1;
        }
        if (!themes.useShellTheme(themeName)) {
            OutputFormatter.printError("Failed to apply theme '" + themeName + "'");
            return 1;
        }
        putInForce(themeName);

        OutputFormatter.printSuccess("Applied theme: " + themeName);
        printDescription(themeName);
        reportWhereItIsKept(themeName);
        if (options.verbose()) {
            ThemeListing.printSample();
        }
        return 0;
    }

    private void reportWhereItIsKept(String themeName) {
        if (!options.save()) {
            OutputFormatter.printInfo("Theme applied for this session only");
            OutputFormatter.printInfo("Use --save flag to persist this theme selection");
            return;
        }
        if (saveToConfig(themeName)) {
            OutputFormatter.printSuccess("Theme saved to configuration");
        } else {
            OutputFormatter.printWarning("Theme applied but not saved to configuration");
        }
    }

    /**
     * Goes back to the default theme, and saves that when {@code --save} was given.
     *
     * @return the exit code
     */
    int reset() {
        String defaultTheme = TuiThemes.DEFAULT_THEME;

        OutputFormatter.printInfo("Resetting to default theme: " + defaultTheme);

        if (!themes.useShellTheme(defaultTheme)) {
            OutputFormatter.printError("Failed to reset to default theme");
            return 1;
        }
        putInForce(defaultTheme);

        boolean saved = options.save() && saveToConfig(defaultTheme);
        if (options.save() && !saved) {
            OutputFormatter.printWarning("Theme reset but not saved to configuration");
        } else {
            OutputFormatter.printSuccess("Reset to default theme: " + defaultTheme);
        }
        return 0;
    }

    /**
     * Puts a theme the shell already uses in force on the console as well, and, for a change
     * that is not saved, in the configuration held in memory.
     *
     * <p>The in-memory configuration matters even unsaved: {@link ActiveThemes#followConfiguration}
     * reads the theme from it, and would otherwise put the previous theme back. Nothing is written
     * to disk.</p>
     */
    private void putInForce(String themeName) {
        if (!options.save()) {
            config.getConfig().getUi().setColorTheme(themeName);
        }
        applyToConsole(themeName);
    }

    /**
     * Draws a sample in the named theme, or in every theme when none is named, and leaves the
     * console's theme as it found it.
     *
     * @return the exit code
     */
    int preview() {
        // Captured so 'preview' is read-only: applying a theme changes the console's theme for the
        // run, so the prior theme is put back once the sample is drawn.
        ColorTheme priorTheme = themes.consoleTheme();
        String priorThemeName = priorTheme != null ? priorTheme.getName() : null;

        if (!options.namesATheme()) {
            previewAll(priorThemeName);
            return 0;
        }

        String themeName = options.themeName();
        if (!isKnownOrExplained(themeName)) {
            return 1;
        }

        OutputFormatter.printHeader("Theme Preview: " + themeName);
        printDescription(themeName);

        try {
            applyToConsole(themeName);
            ThemeListing.printSample();
        } finally {
            restoreConsoleTheme(priorThemeName);
        }
        return 0;
    }

    private void previewAll(String priorThemeName) {
        OutputFormatter.printHeader("TUI Theme Previews");

        List<String> themeNames = new ArrayList<>(TuiThemes.getAvailableThemes());
        Collections.sort(themeNames);

        try {
            for (String name : themeNames) {
                OutputFormatter.printSubheader("Theme: " + name);
                applyToConsole(name);
                ThemeListing.printSample();
            }
        } finally {
            restoreConsoleTheme(priorThemeName);
        }
    }

    /** Puts back the console theme captured before a preview. */
    private void restoreConsoleTheme(String priorThemeName) {
        if (priorThemeName != null) {
            themes.useConsoleTheme(priorThemeName);
        }
    }

    /**
     * Makes the console draw in the theme from now on, for this session.
     *
     * <p>{@link ActiveThemes#followConfiguration} is deliberately not called: it reads the theme
     * from the configuration and would undo this change.</p>
     */
    private void applyToConsole(String themeName) {
        if (!themes.useConsoleTheme(themeName)) {
            OutputFormatter.printWarning("Theme '" + themeName
                                         + "' not available in ColorThemes");
        }
    }

    /**
     * Writes the theme choice to the configuration file.
     *
     * <p>Returns what actually happened, so that both callers' failure messages -- "Theme applied
     * but not saved to configuration" and "Theme reset but not saved to configuration" -- are
     * reached when the file cannot be written.</p>
     *
     * @param themeName the theme to record
     * @return whether the configuration file was written
     */
    private boolean saveToConfig(String themeName) {
        config.getConfig().getUi().setColorTheme(themeName);
        boolean saved = config.saveConfig();

        // The session gets the theme either way: the colours are already on screen, and
        // withholding them because the file could not be written helps nobody. What the write
        // decides is what the caller may say about the next run.
        themes.followConfiguration();
        return saved;
    }

    /**
     * Whether the TUI has a theme of this name; when it has not, says so and lists those it has.
     */
    private static boolean isKnownOrExplained(String themeName) {
        if (TuiThemes.getAvailableThemes().contains(themeName)) {
            return true;
        }
        OutputFormatter.printError("Theme '" + themeName + "' not found");
        printAvailableThemes();
        return false;
    }

    private static void printAvailableThemes() {
        OutputFormatter.printInfo("Available themes: "
                                  + String.join(", ", TuiThemes.getAvailableThemes()));
    }

    private static void printDescription(String themeName) {
        TuiTheme theme = TuiThemes.getTheme(themeName);
        if (theme != null) {
            OutputFormatter.printInfo("Description: " + theme.getDescription());
        }
    }
}
