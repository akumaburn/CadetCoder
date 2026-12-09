package com.eonmux.cadetcoder.ui;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The colour themes the console can be drawn in.
 *
 * <p>Which one is in force belongs to the run, and is held by {@link ActiveThemes}.</p>
 *
 * <p>Immutable once the class is loaded, and thread-safe.</p>
 */
public final class ColorThemes {
    private static final Map<String, ColorTheme> themes = builtIn();
    private static final String DIM   = "\u001B[2m";
    // Foreground colors
    private static final String BLACK   = "\u001B[30m";
    private static final String RED     = "\u001B[31m";
    private static final String GREEN   = "\u001B[32m";
    private static final String YELLOW  = "\u001B[33m";
    private static final String BLUE    = "\u001B[34m";
    private static final String MAGENTA = "\u001B[35m";
    private static final String CYAN    = "\u001B[36m";
    private static final String WHITE   = "\u001B[37m";
    // Bright foreground colors
    private static final String BRIGHT_BLACK   = "\u001B[90m";
    private static final String BRIGHT_RED     = "\u001B[91m";
    private static final String BRIGHT_GREEN   = "\u001B[92m";
    private static final String BRIGHT_YELLOW  = "\u001B[93m";
    private static final String BRIGHT_BLUE    = "\u001B[94m";
    private static final String BRIGHT_MAGENTA = "\u001B[95m";
    private static final String BRIGHT_CYAN    = "\u001B[96m";
    private static final String BRIGHT_WHITE   = "\u001B[97m";

    private ColorThemes() {
    }

    /** Every predefined theme, by name. */
    private static Map<String, ColorTheme> builtIn() {
        Map<String, ColorTheme> named = new HashMap<>();
        for (ColorTheme theme : List.of(matrixTheme(), defaultTheme(), solarizedDarkTheme(),
                                        solarizedLightTheme(), monokaiTheme(), draculaTheme(),
                                        nordTheme(), gruvboxDarkTheme(), oneDarkTheme(),
                                        modernTheme())) {
            named.put(theme.getName(), theme);
        }
        return Collections.unmodifiableMap(named);
    }

    /**
     * Build a 24-bit truecolor foreground SGR escape ({@code ESC[38;2;R;G;Bm}) from
     * an {@code "#RRGGBB"} hex string. Used by truecolor themes so they render with
     * their authentic published palettes rather than collapsing onto the 16 basic
     * ANSI colours.
     */
    private static String fg(String hex) {
        return "\u001B[38;2;" + rgb(hex) + "m";
    }

    /**
     * Build a 24-bit truecolor background SGR escape ({@code ESC[48;2;R;G;Bm}) from an
     * {@code "#RRGGBB"} hex string. The background counterpart of {@link #fg}.
     */
    private static String bg(String hex) {
        return "\u001B[48;2;" + rgb(hex) + "m";
    }

    /** The {@code R;G;B} parameters an SGR colour escape takes, from {@code "#RRGGBB"}. */
    private static String rgb(String hex) {
        int rgb = Integer.parseInt(hex.substring(1), 16);
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        return r + ";" + g + ";" + b;
    }

    private static ColorTheme modernTheme() {
        // Modern dark theme (graphite background + calm teal/blue accent), expressed
        // in authentic 24-bit truecolor to match the TUI 'modern' theme. It is the only theme
        // that paints backgrounds: the surfaces and tints are truecolour, and a theme defined in
        // 16-colour terms cannot name one safely (see ColorTheme's background fields).
        return ColorTheme.named("modern",
                        "Modern dark theme with a graphite background and a calm accent")
                // teal accent header, bright graphite text subheader
                .headers(fg("#56b6c2"), fg("#d7dae0"))
                // green, amber, red, blue
                .notices(fg("#98c379"), fg("#e5c07b"), fg("#e06c75"), fg("#61afef"))
                // purple command, amber string, teal path
                .code(fg("#c678dd"), fg("#e5c07b"), fg("#56b6c2"))
                // teal (primary), blue (secondary), muted comment grey
                .accents(fg("#56b6c2"), fg("#61afef"), fg("#5c6370"))
                // raised surface for step strips, and the banner layer
                .surfaces(bg("#232833"), bg("#2b303b"))
                // dark moss, dark amber and dark red under their own hues
                .tints(bg("#243019"), bg("#332a14"), bg("#37222c"))
                .build();
    }

    private static ColorTheme matrixTheme() {
        return ColorTheme.named("matrix",
                        "Matrix-style green on black theme with digital aesthetics")
                .headers(BRIGHT_GREEN, GREEN)
                // yellow and bright red for visibility against black
                .notices(BRIGHT_GREEN, BRIGHT_YELLOW, BRIGHT_RED, GREEN)
                // cyan for command differentiation
                .code(BRIGHT_CYAN, GREEN, BRIGHT_GREEN)
                // white for special highlights, cyan for secondary ones, dimmed green for the rest
                .accents(BRIGHT_WHITE, CYAN, DIM + GREEN)
                .build();
    }

    private static ColorTheme defaultTheme() {
        return ColorTheme.named("default", "Classic terminal colors with good contrast")
                .headers(BLUE, WHITE)
                .notices(GREEN, YELLOW, RED, BLUE)
                .code(CYAN, GREEN, YELLOW)
                .accents(MAGENTA, BRIGHT_CYAN, BRIGHT_BLACK)
                .build();
    }

    private static ColorTheme solarizedDarkTheme() {
        // Solarized color values approximated with ANSI
        return ColorTheme.named("solarized-dark", "Solarized dark theme with reduced brightness")
                .headers(CYAN, BRIGHT_WHITE)
                .notices(GREEN, YELLOW, RED, BLUE)
                .code(BRIGHT_BLUE, CYAN, BRIGHT_YELLOW)
                .accents(MAGENTA, BRIGHT_CYAN, BRIGHT_BLACK)
                .build();
    }

    private static ColorTheme solarizedLightTheme() {
        return ColorTheme.named("solarized-light", "Solarized light theme for bright terminals")
                .headers(BLUE, BLACK)
                .notices(GREEN, YELLOW, RED, CYAN)
                .code(BLUE, CYAN, MAGENTA)
                .accents(BRIGHT_MAGENTA, BRIGHT_BLUE, BRIGHT_BLACK)
                .build();
    }

    private static ColorTheme monokaiTheme() {
        return ColorTheme.named("monokai", "Monokai theme with vibrant colors")
                .headers(BRIGHT_MAGENTA, BRIGHT_WHITE)
                .notices(BRIGHT_GREEN, BRIGHT_YELLOW, BRIGHT_RED, BRIGHT_BLUE)
                .code(BRIGHT_CYAN, YELLOW, GREEN)
                .accents(MAGENTA, BRIGHT_BLUE, BRIGHT_BLACK)
                .build();
    }

    private static ColorTheme draculaTheme() {
        return ColorTheme.named("dracula", "Dracula theme with purple accents")
                .headers(BRIGHT_MAGENTA, BRIGHT_WHITE)
                .notices(BRIGHT_GREEN, BRIGHT_YELLOW, BRIGHT_RED, BRIGHT_CYAN)
                .code(BRIGHT_MAGENTA, BRIGHT_YELLOW, BRIGHT_BLUE)
                .accents(MAGENTA, CYAN, BRIGHT_BLACK)
                .build();
    }

    private static ColorTheme nordTheme() {
        return ColorTheme.named("nord", "Nord theme with cool blue tones")
                .headers(BRIGHT_BLUE, BRIGHT_WHITE)
                .notices(BRIGHT_GREEN, YELLOW, BRIGHT_RED, BRIGHT_CYAN)
                .code(BRIGHT_BLUE, GREEN, BRIGHT_YELLOW)
                .accents(BRIGHT_MAGENTA, CYAN, BRIGHT_BLACK)
                .build();
    }

    private static ColorTheme gruvboxDarkTheme() {
        return ColorTheme.named("gruvbox-dark", "Gruvbox dark theme with warm colors")
                .headers(BRIGHT_YELLOW, BRIGHT_WHITE)
                .notices(BRIGHT_GREEN, YELLOW, BRIGHT_RED, BRIGHT_BLUE)
                .code(BRIGHT_CYAN, GREEN, BRIGHT_YELLOW)
                .accents(BRIGHT_MAGENTA, CYAN, BRIGHT_BLACK)
                .build();
    }

    private static ColorTheme oneDarkTheme() {
        return ColorTheme.named("one-dark", "One Dark theme from Atom editor")
                .headers(BRIGHT_BLUE, BRIGHT_WHITE)
                .notices(BRIGHT_GREEN, BRIGHT_YELLOW, BRIGHT_RED, BRIGHT_CYAN)
                .code(BRIGHT_MAGENTA, GREEN, YELLOW)
                .accents(BRIGHT_MAGENTA, BRIGHT_BLUE, BRIGHT_BLACK)
                .build();
    }

    /**
     * Get all available theme names
     *
     * @return a read-only view of the names
     */
    public static Set<String> getAvailableThemes() {
        return themes.keySet();
    }

    /**
     * Get theme by name
     *
     * @param themeName the theme's name
     * @return the theme, or {@code null} when there is none of that name
     */
    public static ColorTheme getTheme(String themeName) {
        return themes.get(themeName);
    }

    /**
     * Get theme descriptions for display
     *
     * @return each theme's description, by name
     */
    public static Map<String, String> getThemeDescriptions() {
        Map<String, String> descriptions = new HashMap<>();
        for (Map.Entry<String, ColorTheme> entry : themes.entrySet()) {
            descriptions.put(entry.getKey(), entry.getValue().getDescription());
        }
        return descriptions;
    }
}
