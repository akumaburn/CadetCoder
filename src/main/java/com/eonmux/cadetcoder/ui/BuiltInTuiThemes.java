package com.eonmux.cadetcoder.ui;

import com.eonmux.cadetcoder.ui.ThemePalettes.Default;
import com.eonmux.cadetcoder.ui.ThemePalettes.Dracula;
import com.eonmux.cadetcoder.ui.ThemePalettes.GruvboxDark;
import com.eonmux.cadetcoder.ui.ThemePalettes.Matrix;
import com.eonmux.cadetcoder.ui.ThemePalettes.Modern;
import com.eonmux.cadetcoder.ui.ThemePalettes.Monokai;
import com.eonmux.cadetcoder.ui.ThemePalettes.Nord;
import com.eonmux.cadetcoder.ui.ThemePalettes.OneDark;
import com.eonmux.cadetcoder.ui.ThemePalettes.SolarizedDark;
import com.eonmux.cadetcoder.ui.ThemePalettes.SolarizedLight;

import dev.tamboui.style.Color;
import dev.tamboui.style.Modifier;
import dev.tamboui.style.Style;

import java.util.List;

/**
 * The themes the interactive shell ships with.
 *
 * <p>Every theme is expressed in true 24-bit colour using the authentic, published palette for
 * each scheme (see {@link ThemePalettes}), so themes such as Dracula, Nord, Gruvbox, Monokai and
 * One Dark are visually distinct rather than collapsing onto the 16 basic ANSI colours.</p>
 *
 * <p>Every style here is one of four kinds -- plain, bold, dim, or bold and blinking -- over a
 * foreground and an optional background, each given as a hex colour.</p>
 *
 * <p>Thread-safe: it holds no state, and every theme it builds is immutable.</p>
 */
final class BuiltInTuiThemes {

    private BuiltInTuiThemes() {
    }

    /**
     * Every built-in theme, in the order they are offered.
     *
     * @return the themes, as an unmodifiable list
     */
    static List<TuiTheme> all() {
        return List.of(modernTheme(), matrixTheme(), defaultTheme(), solarizedDarkTheme(),
                       solarizedLightTheme(), monokaiTheme(), nordTheme(), draculaTheme(),
                       gruvboxDarkTheme(), oneDarkTheme());
    }

    /** A style with no modifier, on the terminal's own background. */
    private static Style plain(String foreground) {
        return styled(foreground, null);
    }

    /** A style with no modifier. */
    private static Style plain(String foreground, String background) {
        return styled(foreground, background);
    }

    /** A bold style, on the terminal's own background. */
    private static Style bold(String foreground) {
        return styled(foreground, null, Modifier.BOLD);
    }

    /** A bold style. */
    private static Style bold(String foreground, String background) {
        return styled(foreground, background, Modifier.BOLD);
    }

    /** A dimmed style, on the terminal's own background. */
    private static Style dim(String foreground) {
        return styled(foreground, null, Modifier.DIM);
    }

    /** A dimmed style. */
    private static Style dim(String foreground, String background) {
        return styled(foreground, background, Modifier.DIM);
    }

    /** A bold style that blinks slowly. */
    private static Style boldBlinking(String foreground, String background) {
        return styled(foreground, background, Modifier.BOLD, Modifier.SLOW_BLINK);
    }

    private static Color hex(String colour) {
        return Color.hex(colour);
    }

    private static Style styled(String foreground, String background, Modifier... modifiers) {
        Style style = Style.EMPTY.fg(Color.hex(foreground));
        if (background != null) {
            style = style.bg(Color.hex(background));
        }
        for (Modifier modifier : modifiers) {
            style = style.addModifier(modifier);
        }
        return style;
    }

    /** Modern dark theme: graphite background with a calm teal/blue accent. */
    private static TuiTheme modernTheme() {
        String bg     = Modern.BG;
        String border = Modern.SURFACE;
        String sel    = Modern.SELECTION;
        return TuiTheme.named("modern",
                        "Modern dark theme with a graphite background and a calm accent")
                .window(plain(Modern.TEXT, bg), plain(Modern.ACCENT_TEAL, border), bold(Modern.ACCENT_TEAL, bg))
                .text(plain(Modern.TEXT, bg), bold(Modern.TEXT, bg), plain(bg, sel), bold(Modern.BRIGHT, bg))
                .fields(bold(Modern.TEXT, bg), dim(Modern.DIM, bg), plain(bg, sel))
                .notices(plain(Modern.SUCCESS), plain(Modern.WARNING), bold(Modern.ERROR), plain(Modern.INFO))
                .code(bold(Modern.COMMAND), plain(Modern.PATH), plain(Modern.STRING))
                .accents(bold(Modern.ACCENT_TEAL), plain(Modern.ACCENT_BLUE), dim(Modern.DIM), bold(Modern.BRIGHT))
                .menu(plain(Modern.TEXT, bg), plain(bg, sel), bold(Modern.ACCENT_TEAL), dim(Modern.DIM))
                .labels(plain(Modern.TEXT, bg), plain(Modern.TEXT, bg))
                .surfaces(hex(Modern.SURFACE_BG), hex(Modern.SURFACE_STRONG_BG))
                .tints(hex(Modern.TINT_SUCCESS), hex(Modern.TINT_WARNING), hex(Modern.TINT_ERROR))
                .build();
    }

    /** Matrix theme: layered greens on near-black with digital aesthetics. */
    private static TuiTheme matrixTheme() {
        String bg  = Matrix.BG;
        String sel = Matrix.SELECTION;
        return TuiTheme.named("matrix",
                        "Matrix-style green on black theme with digital aesthetics")
                .window(plain(Matrix.NORMAL, bg), bold(Matrix.BRIGHT, bg), bold(Matrix.BRIGHT, bg))
                .text(plain(Matrix.NORMAL, bg), bold(Matrix.NORMAL, bg), plain(bg, sel),
                      boldBlinking(Matrix.HIGHLIGHT, bg))
                .fields(bold(Matrix.NORMAL, bg), dim(Matrix.DIM, bg), plain(bg, sel))
                .notices(bold(Matrix.SUCCESS), bold(Matrix.WARNING), bold(Matrix.ERROR), plain(Matrix.INFO))
                .code(bold(Matrix.ACCENT2), bold(Matrix.BRIGHT), plain(Matrix.NORMAL))
                .accents(bold(Matrix.ACCENT1), plain(Matrix.ACCENT2), dim(Matrix.DIM), bold(Matrix.BRIGHT))
                .menu(plain(Matrix.NORMAL, bg), plain(bg, sel), bold(Matrix.BRIGHT), dim(Matrix.DIM))
                .labels(plain(Matrix.NORMAL, bg), plain(Matrix.NORMAL, bg))
                .surfaces(hex(Matrix.SURFACE_BG), hex(Matrix.SURFACE_STRONG_BG))
                .tints(hex(Matrix.TINT_SUCCESS), hex(Matrix.TINT_WARNING), hex(Matrix.TINT_ERROR))
                .build();
    }

    /** Clean modern blue (Turbo Vision-inspired) in true colour. */
    private static TuiTheme defaultTheme() {
        String bg     = Default.BG;
        String panel  = Default.DEEP_BLUE;
        String border = Default.SURFACE;
        String sel    = Default.SELECTION;
        return TuiTheme.named("default",
                        "Classic blue and white theme reminiscent of Turbo Vision")
                .window(plain(Default.TEXT, bg), plain(Default.GOLD, border), bold(Default.GOLD, panel))
                .text(plain(Default.TEXT, bg), bold(Default.TEXT, bg), plain(bg, sel), bold(Default.GOLD, bg))
                .fields(bold(Default.BRIGHT, bg), dim(Default.DIM, bg), plain(bg, sel))
                .notices(bold(Default.SUCCESS), bold(Default.WARNING), bold(Default.ERROR), plain(Default.INFO))
                .code(plain(Default.COMMAND), plain(Default.PATH), plain(Default.STRING))
                .accents(bold(Default.GOLD), bold(Default.INFO), dim(Default.DIM), bold(Default.BRIGHT))
                .menu(plain(Default.TEXT, panel), plain(panel, Default.GOLD), bold(Default.GOLD, panel),
                      dim(Default.DIM, panel))
                .labels(plain(Default.TEXT, bg), plain(Default.TEXT, panel))
                .surfaces(hex(Default.SURFACE_BG), hex(Default.SURFACE_STRONG_BG))
                .tints(hex(Default.TINT_SUCCESS), hex(Default.TINT_WARNING), hex(Default.TINT_ERROR))
                .build();
    }

    /** Solarized Dark (Ethan Schoonover). */
    private static TuiTheme solarizedDarkTheme() {
        String bg  = SolarizedDark.BASE03;
        String sel = SolarizedDark.BASE02;
        return TuiTheme.named("solarized-dark",
                        "Solarized dark theme with reduced brightness")
                .window(plain(SolarizedDark.BASE0, bg), plain(SolarizedDark.CYAN, sel), bold(SolarizedDark.CYAN, bg))
                .text(plain(SolarizedDark.BASE0, bg), bold(SolarizedDark.BASE1, bg), plain(bg, SolarizedDark.CYAN),
                      bold(SolarizedDark.CYAN, bg))
                .fields(bold(SolarizedDark.BLUE, bg), dim(SolarizedDark.BASE01, bg), plain(bg, SolarizedDark.CYAN))
                .notices(plain(SolarizedDark.GREEN), plain(SolarizedDark.YELLOW), plain(SolarizedDark.RED),
                         plain(SolarizedDark.BLUE))
                .code(bold(SolarizedDark.VIOLET), plain(SolarizedDark.CYAN), plain(SolarizedDark.YELLOW))
                .accents(plain(SolarizedDark.MAGENTA), bold(SolarizedDark.CYAN), dim(SolarizedDark.BASE01),
                         bold(SolarizedDark.BASE1))
                .menu(plain(SolarizedDark.BASE0, bg), plain(bg, SolarizedDark.CYAN), bold(SolarizedDark.YELLOW),
                      dim(SolarizedDark.BASE01, bg))
                .labels(plain(SolarizedDark.BASE0, bg), plain(SolarizedDark.BASE0, bg))
                .surfaces(hex(SolarizedDark.SURFACE_BG), hex(SolarizedDark.SURFACE_STRONG_BG))
                .tints(hex(SolarizedDark.TINT_SUCCESS), hex(SolarizedDark.TINT_WARNING),
                       hex(SolarizedDark.TINT_ERROR))
                .build();
    }

    /** Solarized Light (Ethan Schoonover). */
    private static TuiTheme solarizedLightTheme() {
        String bg  = SolarizedLight.BASE3;
        String sel = SolarizedLight.BASE2;
        return TuiTheme.named("solarized-light",
                        "Solarized light theme for bright terminals")
                .window(plain(SolarizedLight.BASE00, bg), plain(SolarizedLight.BLUE, sel),
                        bold(SolarizedLight.BLUE, bg))
                .text(plain(SolarizedLight.BASE00, bg), bold(SolarizedLight.BASE01, bg),
                      plain(bg, SolarizedLight.BLUE), bold(SolarizedLight.BLUE, bg))
                .fields(plain(SolarizedLight.BLUE, bg), dim(SolarizedLight.BASE1, bg), plain(bg, SolarizedLight.BLUE))
                .notices(plain(SolarizedLight.GREEN), plain(SolarizedLight.YELLOW), plain(SolarizedLight.RED),
                         plain(SolarizedLight.CYAN))
                .code(plain(SolarizedLight.VIOLET), plain(SolarizedLight.CYAN), plain(SolarizedLight.ORANGE))
                .accents(bold(SolarizedLight.MAGENTA), bold(SolarizedLight.BLUE), dim(SolarizedLight.BASE1),
                         bold(SolarizedLight.BASE01))
                .menu(plain(SolarizedLight.BASE00, bg), plain(bg, SolarizedLight.BLUE), bold(SolarizedLight.BLUE, bg),
                      dim(SolarizedLight.BASE1, bg))
                .labels(plain(SolarizedLight.BASE00, bg), plain(SolarizedLight.BASE00, bg))
                .surfaces(hex(SolarizedLight.SURFACE_BG), hex(SolarizedLight.SURFACE_STRONG_BG))
                .tints(hex(SolarizedLight.TINT_SUCCESS), hex(SolarizedLight.TINT_WARNING),
                       hex(SolarizedLight.TINT_ERROR))
                .build();
    }

    /** Monokai (Wimer Hazenberg). */
    private static TuiTheme monokaiTheme() {
        String bg  = Monokai.BG;
        String sel = Monokai.SELECTION;
        return TuiTheme.named("monokai",
                        "Monokai theme with vibrant colors")
                .window(plain(Monokai.TEXT, bg), plain(Monokai.PINK, sel), bold(Monokai.PINK, bg))
                .text(plain(Monokai.TEXT, bg), bold(Monokai.TEXT, bg), plain(bg, Monokai.PINK),
                      bold(Monokai.BLUE, bg))
                .fields(bold(Monokai.BLUE, bg), dim(Monokai.COMMENT, bg), plain(bg, Monokai.BLUE))
                .notices(bold(Monokai.GREEN), bold(Monokai.ORANGE), bold(Monokai.PINK), bold(Monokai.BLUE))
                .code(bold(Monokai.PURPLE), plain(Monokai.GREEN), plain(Monokai.YELLOW))
                .accents(bold(Monokai.PINK), bold(Monokai.BLUE), dim(Monokai.COMMENT), bold(Monokai.TEXT))
                .menu(plain(Monokai.TEXT, bg), plain(bg, Monokai.PINK), bold(Monokai.PINK), dim(Monokai.COMMENT, bg))
                .labels(plain(Monokai.TEXT, bg), plain(Monokai.TEXT, bg))
                .surfaces(hex(Monokai.SURFACE_BG), hex(Monokai.SURFACE_STRONG_BG))
                .tints(hex(Monokai.TINT_SUCCESS), hex(Monokai.TINT_WARNING), hex(Monokai.TINT_ERROR))
                .build();
    }

    /** Nord (Arctic Ice Studio). */
    private static TuiTheme nordTheme() {
        String bg  = Nord.NIGHT0;
        return TuiTheme.named("nord",
                        "Nord theme with cool blue tones")
                .window(plain(Nord.SNOW0, bg), plain(Nord.FROST2, Nord.NIGHT2), bold(Nord.FROST1, bg))
                .text(plain(Nord.SNOW0, bg), bold(Nord.SNOW2, bg), plain(bg, Nord.FROST1), bold(Nord.FROST1, bg))
                .fields(bold(Nord.FROST2, bg), dim(Nord.NIGHT3, bg), plain(bg, Nord.FROST1))
                .notices(plain(Nord.GREEN), plain(Nord.ORANGE), bold(Nord.RED), plain(Nord.FROST1))
                .code(bold(Nord.PURPLE), plain(Nord.FROST0), plain(Nord.YELLOW))
                .accents(bold(Nord.FROST1), plain(Nord.FROST0), dim(Nord.NIGHT3), bold(Nord.SNOW2))
                .menu(plain(Nord.SNOW0, bg), plain(bg, Nord.FROST1), bold(Nord.FROST1), dim(Nord.NIGHT3, bg))
                .labels(plain(Nord.SNOW0, bg), plain(Nord.SNOW0, bg))
                .surfaces(hex(Nord.SURFACE_BG), hex(Nord.SURFACE_STRONG_BG))
                .tints(hex(Nord.TINT_SUCCESS), hex(Nord.TINT_WARNING), hex(Nord.TINT_ERROR))
                .build();
    }

    /** Dracula (Zeno Rocha). */
    private static TuiTheme draculaTheme() {
        String bg  = Dracula.BG;
        String sel = Dracula.CURRENT;
        return TuiTheme.named("dracula",
                        "Dracula theme with purple accents")
                .window(plain(Dracula.TEXT, bg), plain(Dracula.PURPLE, sel), bold(Dracula.PINK, bg))
                .text(plain(Dracula.TEXT, bg), bold(Dracula.TEXT, bg), plain(bg, Dracula.PINK),
                      bold(Dracula.PURPLE, bg))
                .fields(bold(Dracula.PURPLE, bg), dim(Dracula.COMMENT, bg), plain(bg, Dracula.PINK))
                .notices(bold(Dracula.GREEN), bold(Dracula.ORANGE), bold(Dracula.RED), bold(Dracula.CYAN))
                .code(bold(Dracula.PINK), plain(Dracula.GREEN), plain(Dracula.YELLOW))
                .accents(bold(Dracula.PURPLE), plain(Dracula.CYAN), dim(Dracula.COMMENT), bold(Dracula.TEXT))
                .menu(plain(Dracula.TEXT, bg), plain(bg, Dracula.PINK), bold(Dracula.PINK), dim(Dracula.COMMENT, bg))
                .labels(plain(Dracula.TEXT, bg), plain(Dracula.TEXT, bg))
                .surfaces(hex(Dracula.SURFACE_BG), hex(Dracula.SURFACE_STRONG_BG))
                .tints(hex(Dracula.TINT_SUCCESS), hex(Dracula.TINT_WARNING), hex(Dracula.TINT_ERROR))
                .build();
    }

    /** Gruvbox Dark (Pavel Pertsev). */
    private static TuiTheme gruvboxDarkTheme() {
        String bg  = GruvboxDark.BG;
        String sel = GruvboxDark.BG_SOFT;
        return TuiTheme.named("gruvbox-dark",
                        "Gruvbox dark theme with warm colors")
                .window(plain(GruvboxDark.FG, bg), plain(GruvboxDark.YELLOW, sel), bold(GruvboxDark.YELLOW, bg))
                .text(plain(GruvboxDark.FG, bg), bold(GruvboxDark.FG, bg), plain(bg, GruvboxDark.YELLOW),
                      bold(GruvboxDark.ORANGE, bg))
                .fields(bold(GruvboxDark.AQUA, bg), dim(GruvboxDark.GRAY, bg), plain(bg, GruvboxDark.YELLOW))
                .notices(bold(GruvboxDark.GREEN), plain(GruvboxDark.YELLOW), bold(GruvboxDark.RED),
                         bold(GruvboxDark.BLUE))
                .code(bold(GruvboxDark.PURPLE), plain(GruvboxDark.AQUA), plain(GruvboxDark.YELLOW))
                .accents(bold(GruvboxDark.ORANGE), plain(GruvboxDark.AQUA), dim(GruvboxDark.GRAY),
                         bold(GruvboxDark.FG))
                .menu(plain(GruvboxDark.FG, bg), plain(bg, GruvboxDark.YELLOW), bold(GruvboxDark.YELLOW),
                      dim(GruvboxDark.GRAY, bg))
                .labels(plain(GruvboxDark.FG, bg), plain(GruvboxDark.FG, bg))
                .surfaces(hex(GruvboxDark.SURFACE_BG), hex(GruvboxDark.SURFACE_STRONG_BG))
                .tints(hex(GruvboxDark.TINT_SUCCESS), hex(GruvboxDark.TINT_WARNING), hex(GruvboxDark.TINT_ERROR))
                .build();
    }

    /** One Dark (Atom). */
    private static TuiTheme oneDarkTheme() {
        String bg  = OneDark.BG;
        String sel = OneDark.SELECTION;
        return TuiTheme.named("one-dark",
                        "One Dark theme from Atom editor")
                .window(plain(OneDark.TEXT, bg), plain(OneDark.BLUE, sel), bold(OneDark.BLUE, bg))
                .text(plain(OneDark.TEXT, bg), bold(OneDark.BRIGHT, bg), plain(bg, OneDark.BLUE),
                      bold(OneDark.CYAN, bg))
                .fields(bold(OneDark.MAGENTA, bg), dim(OneDark.GUTTER, bg), plain(bg, OneDark.BLUE))
                .notices(bold(OneDark.GREEN), bold(OneDark.YELLOW), bold(OneDark.RED), bold(OneDark.BLUE))
                .code(bold(OneDark.MAGENTA), plain(OneDark.GREEN), plain(OneDark.YELLOW))
                .accents(bold(OneDark.CYAN), bold(OneDark.BLUE), dim(OneDark.GUTTER), bold(OneDark.BRIGHT))
                .menu(plain(OneDark.TEXT, bg), plain(bg, OneDark.BLUE), bold(OneDark.MAGENTA),
                      dim(OneDark.GUTTER, bg))
                .labels(plain(OneDark.TEXT, bg), plain(OneDark.TEXT, bg))
                .surfaces(hex(OneDark.SURFACE_BG), hex(OneDark.SURFACE_STRONG_BG))
                .tints(hex(OneDark.TINT_SUCCESS), hex(OneDark.TINT_WARNING), hex(OneDark.TINT_ERROR))
                .build();
    }
}
