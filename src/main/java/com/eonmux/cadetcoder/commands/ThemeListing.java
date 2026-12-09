package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.config.UiConfig;
import com.eonmux.cadetcoder.ui.ActiveThemes;
import com.eonmux.cadetcoder.ui.Glyphs;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.ThemedOutputFormatter;
import com.eonmux.cadetcoder.ui.TuiTheme;
import com.eonmux.cadetcoder.ui.TuiThemes;
import com.eonmux.cadetcoder.ui.UnifiedOutput;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * The {@code theme} actions that only report: the list of themes, the active one, and whether
 * every theme is fit for the TUI. None of them changes which theme is in force.
 */
final class ThemeListing {

    /** The shared glyph set, so this listing degrades with the rest of the console. */
    private static final Glyphs GLYPHS = Glyphs.system();

    private static final String LIST_USAGE = "Usage:\n"
            + "  cadet theme set <name>     - Apply a theme\n"
            + "  cadet theme current        - Show current theme info";

    private final ThemeOptions           options;
    /** The interface settings, whose {@code colorTheme} is the theme the next save writes. */
    private final UiConfig ui;
    /** The themes in force in the run. */
    private final ActiveThemes           themes;

    /**
     * @param options what the invocation asked for; only {@code verbose} matters here
     * @param ui      the interface settings, whose {@code colorTheme} is the theme the next save
     *                writes
     * @param themes  the themes in force in the run
     */
    ThemeListing(ThemeOptions options, UiConfig ui, ActiveThemes themes) {
        this.options = options;
        this.ui      = ui;
        this.themes  = themes;
    }

    /**
     * Lists every TUI theme, marking the active one.
     *
     * @return the exit code
     */
    int list() {
        OutputFormatter.printHeader("Available TUI Themes");

        Map<String, String> descriptions = TuiThemes.getThemeDescriptions();
        List<String> themeNames = new ArrayList<>(descriptions.keySet());
        Collections.sort(themeNames);

        // ONE message, not one per row. printInfo marks the first line and indents the rest, so a
        // listing rendered as a block reads as a block; a call per row put an information glyph in
        // front of every theme name, as though each were a separate notice.
        OutputFormatter.printInfo(listing(themeNames, descriptions, activeThemeName()));

        OutputFormatter.println();
        OutputFormatter.printInfo(LIST_USAGE);
        return 0;
    }

    private String listing(List<String> themeNames, Map<String, String> descriptions,
                           String activeThemeName) {
        // The name column is only padded when something follows it. Padding every row to a fixed
        // width wrote trailing spaces to the end of each line, invisible in the terminal and carried
        // along by a copy-paste.
        int nameWidth = 0;
        for (String name : themeNames) {
            nameWidth = Math.max(nameWidth, name.length());
        }

        StringBuilder listing = new StringBuilder("Found ").append(themeNames.size())
                .append(themeNames.size() == 1 ? " theme:" : " themes:");
        for (String name : themeNames) {
            // Through the glyph set, so a terminal that cannot render the star gets "*" rather than
            // the replacement character.
            String marker = name.equals(activeThemeName) ? GLYPHS.star() + " active" : "";
            listing.append('\n')
                   .append(row(name, descriptions.get(name), marker, nameWidth).stripTrailing());
        }
        return listing.toString();
    }

    /**
     * One theme's row of the listing.
     *
     * @param name        the theme
     * @param description what it looks like
     * @param marker      the active marker, or empty when the theme is not the active one
     * @param nameWidth   the width of the name column
     * @return the row, which may end in spaces
     */
    private String row(String name, String description, String marker, int nameWidth) {
        String activeSuffix = marker.isEmpty() ? "" : "  " + marker;
        if (options.verbose()) {
            return "  " + pad(name, nameWidth) + "  " + description + activeSuffix;
        }
        return "  " + (marker.isEmpty() ? name : pad(name, nameWidth) + activeSuffix);
    }

    private String activeThemeName() {
        TuiTheme currentTheme = themes.shellTheme();
        return currentTheme != null ? currentTheme.getName() : "unknown";
    }

    /** Left-justifies {@code text} in a {@code width}-wide field. */
    private static String pad(String text, int width) {
        return text.length() >= width ? text : text + " ".repeat(width - text.length());
    }

    /**
     * Shows the active theme, whether it is the one the configuration names, and a sample.
     *
     * @return the exit code
     */
    int current() {
        TuiTheme current = themes.shellTheme();

        OutputFormatter.printHeader("Current TUI Theme");

        if (current == null) {
            OutputFormatter.printWarning("No theme currently active");
            return 1;
        }

        OutputFormatter.printInfo("Name: " + current.getName());
        OutputFormatter.printInfo("Description: " + current.getDescription());
        printPersistence(current.getName());

        OutputFormatter.printSubheader("Theme Sample");
        printSample();
        return 0;
    }

    /** Says whether the active theme is the one the configuration holds, and if not, which is. */
    private void printPersistence(String activeThemeName) {
        String configTheme = ui.getColorTheme();
        boolean isPersisted = activeThemeName.equals(configTheme);

        OutputFormatter.printInfo("Persisted: " + (isPersisted ? "Yes" : "No"));
        if (!isPersisted && configTheme != null) {
            OutputFormatter.printInfo("Config theme: " + configTheme);
        }
    }

    /**
     * Checks every theme for TUI compatibility.
     *
     * @return {@code 0} when every theme passes, {@code 1} when any does not
     */
    int validate() {
        OutputFormatter.printHeader("TUI Theme Validation");

        List<String> issues = TuiThemes.validateThemes();
        if (!issues.isEmpty()) {
            OutputFormatter.printWarning("Found " + issues.size() + " theme validation issues:");
            for (String issue : issues) {
                OutputFormatter.printError("  • " + issue);
            }
            return 1;
        }

        OutputFormatter.printSuccess("All " + TuiThemes.getAvailableThemes().size()
                                     + " themes are properly configured for TUI usage");
        if (options.verbose()) {
            printValidated();
        }
        return 0;
    }

    private void printValidated() {
        OutputFormatter.printInfo("Validated themes: "
                                  + String.join(", ", TuiThemes.getAvailableThemes()));

        TuiTheme current = themes.shellTheme();
        if (current != null) {
            OutputFormatter.printInfo("Current theme: " + current.getName());
        }
    }

    /** Prints a sample of themed output in whatever theme is in force. */
    static void printSample() {
        UnifiedOutput.println();
        ThemedOutputFormatter.printSuccess("Theme successfully applied");
        ThemedOutputFormatter.printWarning("Configuration may need adjustment");
        ThemedOutputFormatter.printError("Sample error message");
        ThemedOutputFormatter.printInfo("Additional information available");
        ThemedOutputFormatter.printPath("/project/src/main.java");
        ThemedOutputFormatter.printString("\"Hello, TUI World!\"");
        UnifiedOutput.println();
    }
}
