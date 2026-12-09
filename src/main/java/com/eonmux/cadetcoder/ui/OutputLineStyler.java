package com.eonmux.cadetcoder.ui;

import dev.tamboui.style.Color;
import dev.tamboui.style.Style;

import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Classifies a line of (ANSI-stripped) shell output into a semantic {@link Kind} and maps it to a
 * {@link Style} from the active {@link TuiTheme}, so the interactive TUI can colour command output
 * by meaning (errors red, success green, the user's own command echo emphasised, and so on).
 *
 * <p>Classification keys off the stable textual prefixes emitted by
 * {@link ThemedOutputFormatter}, the shell's own command echo ({@code > cmd}) and system notices
 * ({@code *** ... ***}), plus code fences. Anything unrecognised renders as normal text. This is
 * pure and side-effect free so it is cheap to call once per visible line per frame and is
 * unit-testable without a terminal.</p>
 *
 * <p><b>Both marker vocabularies are recognised.</b> The formatter emits single-column glyphs on a
 * Unicode terminal ({@code ✓ ⚠ ✗ ℹ ▎ ▸}) and falls back to the bracketed words on a terminal that
 * cannot render them ({@code [OK] [WARN] [ERR] [i] === … === -- … --}), so this classifier accepts
 * either. Accepting both also means output captured on one machine and rendered on another still
 * colours correctly, and that the loggers' own {@code ✓}/{@code ✗} lines — which never went through
 * the formatter — are finally classified instead of rendering as plain body text.</p>
 */
public final class OutputLineStyler {

    /** Semantic category of an output line, and the theme style a line of it is drawn with. */
    public enum Kind {
        USER(theme -> withBackground(theme.getCommand(), theme.getSurface())),
        ERROR(theme -> withBackground(theme.getError(), theme.getErrorBg())),
        WARNING(theme -> withBackground(theme.getWarning(), theme.getWarningBg())),
        SUCCESS(theme -> withBackground(theme.getSuccess(), theme.getSuccessBg())),
        INFO(TuiTheme::getInfo),
        HEADER(theme -> withBackground(theme.getAccent1(), theme.getSurfaceStrong())),
        SUBHEADER(theme -> withBackground(theme.getAccent2(), theme.getSurface())),
        SYSTEM(TuiTheme::getDim),
        CODE(TuiTheme::getString),
        NORMAL(TuiTheme::getTextNormal),

        /**
         * The marker opening one iteration of an agent loop.
         *
         * <p>Styled as a sub-header, and deliberately NOT one. The shell opens a navigable region
         * for every sub-header a command prints, which is right for a result and wrong for an
         * iteration: a long run emits dozens, so keyboard navigation filled up with "Iteration 7"
         * stops and the results worth returning to were buried among them. Its own kind, so it can
         * look like a heading without becoming somewhere to land.</p>
         */
        ITERATION(theme -> withBackground(theme.getAccent2(), theme.getSurfaceStrong()));

        private final Function<TuiTheme, Style> style;

        Kind(Function<TuiTheme, Style> style) {
            this.style = style;
        }
    }

    /**
     * The Unicode markers, spelled out here rather than read from {@link Glyphs}.
     *
     * <p>{@code Glyphs.system()} answers what <em>this</em> terminal can render; classification must
     * recognise a marker regardless of which terminal produced the line, so it matches both
     * vocabularies unconditionally. Keep these in step with {@code Glyphs}' marker methods and with
     * {@code ShellTranscript.cleanSubheader}, which strips the sub-header marker to title a section.</p>
     */
    public static final String SUCCESS_GLYPH   = "✓";
    public static final String WARNING_GLYPH   = "⚠";
    public static final String ERROR_GLYPH     = "✗";
    public static final String INFO_GLYPH      = "ℹ";
    public static final String HEADER_GLYPH    = "▎";
    public static final String SUBHEADER_GLYPH = "▸";

    /**
     * Opens a new iteration of an agentic run.
     *
     * <p>Spelled differently from {@link #SUBHEADER_GLYPH} so a turn boundary is distinguishable at
     * a glance from a step inside a turn — and, because it classifies as {@link Kind#ITERATION}
     * rather than {@link Kind#SUBHEADER}, it does not open a navigable section. See that constant
     * for why.</p>
     */
    public static final String ITERATION_GLYPH = "\u2022";

    /** The ASCII spelling of {@link #ITERATION_GLYPH}, in the same bracketed family as {@code [OK]}. */
    public static final String ITERATION_GLYPH_ASCII = "[*]";

    private OutputLineStyler() {
    }

    /**
     * The line shapes, in the order they are tried; the first that matches decides the kind.
     *
     * <p>The sub-header and header glyphs do NOT require a space after them, matching the four
     * status glyphs and matching ShellTranscript.cleanSubheader, which strips a bare marker.
     * Requiring it meant a sub-header whose text was empty opened a section in the transcript while
     * rendering as ordinary body text.</p>
     */
    private static final List<LineShape> SHAPES = List.of(
            new LineShape(Kind.ERROR, startsWithAny("[ERR]", "[ERROR]", ERROR_GLYPH)),
            new LineShape(Kind.WARNING, startsWithAny("[WARN]", WARNING_GLYPH)),
            new LineShape(Kind.SUCCESS, startsWithAny("[OK]", SUCCESS_GLYPH)),
            new LineShape(Kind.INFO, startsWithAny(INFO_GLYPH, "[i]")),
            new LineShape(Kind.USER, startsWithAny("> ")),
            new LineShape(Kind.SYSTEM, startsWithAny("*** ")),
            new LineShape(Kind.CODE, startsWithAny("```")),
            new LineShape(Kind.HEADER, enclosedBy("=== ", " ===")),
            new LineShape(Kind.HEADER, startsWithAny(HEADER_GLYPH)),
            new LineShape(Kind.HEADER, OutputLineStyler::isRule),
            new LineShape(Kind.SUBHEADER, enclosedBy("-- ", " --")),
            new LineShape(Kind.SUBHEADER, startsWithAny(SUBHEADER_GLYPH)),
            new LineShape(Kind.ITERATION, startsWithAny(ITERATION_GLYPH, ITERATION_GLYPH_ASCII)));

    /** Classify a raw output line. Never returns {@code null}; blank/{@code null} input is NORMAL. */
    public static Kind classify(String line) {
        if (line == null) {
            return Kind.NORMAL;
        }
        String t = line.stripLeading();
        if (t.isEmpty()) {
            return Kind.NORMAL;
        }
        for (LineShape shape : SHAPES) {
            if (shape.matches().test(t)) {
                return shape.kind();
            }
        }
        return Kind.NORMAL;
    }

    /**
     * Map a {@link Kind} to a theme {@link Style}; falls back to {@link Style#EMPTY} when no theme.
     *
     * <p>Structural and semantic lines are painted with a background in the model of the opencode
     * theme: a banner or a step strip sits on a raised surface (a neutral one step away from the
     * theme's base), the user's own line sits on the softer surface as their message block does in
     * opencode, and a notice sits on a dark tint of its own semantic hue with the accent carried by
     * the text on top. Ordinary text, program output, prose notices and code fences keep the
     * terminal's own background -- painting them would repaint whole listings the tool did not
     * draw.</p>
     */
    public static Style styleFor(Kind kind, TuiTheme theme) {
        if (theme == null) {
            return Style.EMPTY;
        }
        return kind.style.apply(theme);
    }

    /** A style with a background added; the base style stands when there is no background. */
    private static Style withBackground(Style base, Color background) {
        return background == null || base == null ? base : base.bg(background);
    }

    /** Convenience: classify {@code line} and return its style under {@code theme}. */
    public static Style styleFor(String line, TuiTheme theme) {
        return styleFor(classify(line), theme);
    }

    /** A horizontal rule: a run (length >= 4) of '=' or box-drawing line characters only. */
    private static boolean isRule(String t) {
        if (t.length() < 4) {
            return false;
        }
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c != '=' && c != '═' && c != '─') {
                return false;
            }
        }
        return true;
    }

    /** A shape a line of output can take, and the kind of line it makes. */
    private record LineShape(Kind kind, Predicate<String> matches) {
    }

    /** Matches a line that opens with any of the given markers. */
    private static Predicate<String> startsWithAny(String... markers) {
        return t -> {
            for (String marker : markers) {
                if (t.startsWith(marker)) {
                    return true;
                }
            }
            return false;
        };
    }

    /** Matches a line that opens and closes with the given delimiters. */
    private static Predicate<String> enclosedBy(String opening, String closing) {
        return t -> t.startsWith(opening) && t.endsWith(closing);
    }
}
