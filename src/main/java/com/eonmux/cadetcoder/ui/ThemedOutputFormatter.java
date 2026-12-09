package com.eonmux.cadetcoder.ui;

import com.eonmux.cadetcoder.config.UiConfig;
import com.eonmux.cadetcoder.logging.CadetLogger;

import java.util.List;
import java.util.function.BiConsumer;

/**
 * Enhanced output formatter that uses color themes.
 * This class extends the functionality of OutputFormatter to support themes.
 *
 * <p>Each kind of line is laid out by {@link MarkedText}, coloured and painted through
 * {@link ConsoleColour}, and routed through {@link UnifiedOutput}, which is where the text leaves
 * for the terminal or the interactive shell.</p>
 *
 * <p>Thread-safe: every printing thread calls it, and it keeps no state beyond a lazily created
 * logger that any thread may create.</p>
 */
public final class ThemedOutputFormatter {
    private static volatile CadetLogger logger;

    /**
     * The glyph set the console marks lines with.
     *
     * <p>Resolved once from the environment. On a Unicode terminal the markers are single-column
     * glyphs, which is what lets every kind of line start its message in the same column; on a
     * terminal that cannot render them they fall back to the bracketed words this console used
     * before ({@code [OK]}, {@code [WARN]}, {@code [ERR]}, {@code === … ===}, {@code -- … --}), so
     * nothing turns into mojibake and {@link OutputLineStyler} still classifies the line.</p>
     */
    private static final Glyphs GLYPHS = Glyphs.system();

    private ThemedOutputFormatter() {
    }

    public static void printHeader(String text) {
        routeOutput(marked(GLYPHS.headerMarker(), text, GLYPHS.headerCloser(),
                           ColorTheme.ColorType.HEADER));
    }

    /**
     * Renders one marked console line (or block): laid out by {@link MarkedText#compose}, then
     * coloured for its role and painted with its role's background.
     *
     * @param marker the opening marker glyph (or bracketed word)
     * @param text   the message, which may contain newlines
     * @param closer the closing delimiter, empty unless the ASCII fallback needs one
     * @param type   the colour role
     * @return the rendered, colourised block
     */
    private static String marked(String marker, String text, String closer,
                                 ColorTheme.ColorType type) {
        String composed = MarkedText.compose(marker, text, closer);
        return ConsoleColour.paint(ConsoleColour.colorize(composed, type), type);
    }

    /**
     * Route output to appropriate destination (TUI or console)
     */
    public static void routeOutput(String text) {
        // Ensure clean text for TUI mode
        String cleanText = TuiMode.isActive() ? stripAnsiCodes(text) : text;
        // Use UnifiedOutput for automatic routing
        UnifiedOutput.println(cleanText);
    }

    /**
     * Opens a new iteration of an agentic run.
     *
     * <p>Rendered as a sub-header, so the shell opens a navigable section for it exactly as it does
     * for a sub-step, but marked distinctly so a turn boundary is visible while scrolling a long
     * run.</p>
     *
     * <h2>Why it is preceded by a blank line</h2>
     *
     * <p>The marker alone did not separate one turn from the next. A run printed its telemetry, its
     * steps and their output as one unbroken column, and the turn boundary this marker exists to
     * show was the least visible thing on the screen. The blank line is what does the separating;
     * the marker says what the separation is.</p>
     *
     * @param text the turn's label, e.g. {@code Iteration 3}
     */
    public static void printIteration(String text) {
        routeOutput("");
        routeOutput(marked(GLYPHS.iterationMarker(), text, "", ColorTheme.ColorType.HEADER));
    }

    public static void printSubheader(String text) {
        routeOutput(marked(GLYPHS.subheaderMarker(), text, GLYPHS.subheaderCloser(),
                           ColorTheme.ColorType.SUBHEADER));
    }

    public static void printSuccess(String text) {
        routeOutput(marked(GLYPHS.successMarker(), text, "", ColorTheme.ColorType.SUCCESS));
        // Log success messages to file only - the "[OK]" line above is the user-facing copy.
        copyToLogFile(CadetLogger::infoToFile, "SUCCESS: " + text);
    }

    /**
     * Records a line the user was just shown in the rotating log file.
     *
     * @param record the file-only logging method to use
     * @param text   the line to record
     */
    private static void copyToLogFile(BiConsumer<CadetLogger, String> record, String text) {
        record.accept(getLogger(), text);
    }

    private static CadetLogger getLogger() {
        CadetLogger known = logger;
        if (known == null) {
            known  = CadetLogger.getLogger(ThemedOutputFormatter.class);
            logger = known;
        }
        return known;
    }

    public static void printWarning(String text) {
        routeOutput(marked(GLYPHS.warningMarker(), text, "", ColorTheme.ColorType.WARNING));
        // Log warnings to file only - the "[WARN]" line above is the user-facing copy.
        copyToLogFile(CadetLogger::warnToFile, text);
    }

    public static void printError(String text) {
        // Errors always go to stderr
        routeError(marked(GLYPHS.errorMarker(), text, "", ColorTheme.ColorType.ERROR));
        // Log errors to file only - the "[ERR]" line above is the user-facing copy;
        // CadetLogger.error() would print it again (SLF4J console appender plus its own
        // "✗" line), so one error would surface as three lines.
        copyToLogFile(CadetLogger::errorToFile, text);
    }

    /**
     * Renders and routes an error line WITHOUT recording it in the log file.
     *
     * <p>For callers that do their own file logging -- {@link CadetLogger} writes the message and
     * the whole stack trace itself -- so that the message is not written to the rotating log twice.
     * Everything else about the line is identical to {@link #printError}: same marker, same colour,
     * same stream, and it classifies the same way in the shell, which is the point. The loggers used
     * to hand-build their own {@code "✗ "} console line, which was neither themed nor classified,
     * and which sat next to a differently-formatted copy from SLF4J.</p>
     *
     * @param text the message
     */
    public static void printErrorLine(String text) {
        routeError(marked(GLYPHS.errorMarker(), text, "", ColorTheme.ColorType.ERROR));
    }

    /**
     * Renders and routes a warning line WITHOUT recording it in the log file.
     *
     * <p>The warning counterpart of {@link #printErrorLine}, for callers that do their own file
     * logging.</p>
     *
     * @param text the message
     */
    public static void printWarningLine(String text) {
        routeOutput(marked(GLYPHS.warningMarker(), text, "", ColorTheme.ColorType.WARNING));
    }

    /**
     * Route error output to appropriate destination (TUI or console)
     */
    private static void routeError(String text) {
        // Ensure clean text for TUI mode
        String cleanText = TuiMode.isActive() ? stripAnsiCodes(text) : text;
        // Use UnifiedOutput for automatic error routing
        UnifiedOutput.printlnErr(cleanText);
    }

    /**
     * Prints a notice.
     *
     * <h2>Why it carries no marker</h2>
     *
     * <p>Every other marker answers a question the text does not: whether a step worked, whether
     * something is wrong, what a heading opens. "This is information" answers none -- it was on the
     * majority of the lines the program printed, including whole listings and help text, where it
     * added a column of repeated glyphs down the left of output that was plainly prose already.</p>
     *
     * <p>The exception is a message carrying a Markdown fence, which keeps the marker on every
     * line. A fence that starts a line is live: an odd number of them in one message would pair
     * with the next fence printed and swallow everything between the two. A marker in front makes
     * each of them inert, and a message that brings its own code block is rare enough that the
     * glyph is not the noise this removed.</p>
     *
     * <p>In the interactive shell a line's colour comes from its marker, because the shell strips
     * the escape codes and classifies what is left. So a notice is drawn there in the ordinary text
     * colour. On a plain console it still carries the theme's info colour, which survives in the
     * escape codes.</p>
     *
     * @param text the message, which may contain newlines
     */
    public static void printInfo(String text) {
        // Only print to console if verbosity level allows it
        if (isAtLeastNormalVerbosity()) {
            String marker = MarkedText.carriesFence(text) ? GLYPHS.infoMarker() : "";
            routeOutput(marked(marker, text, "", ColorTheme.ColorType.INFO));
        }
        // Always log info messages to file only - the console line above, when verbosity
        // allows it, is the user-facing copy.
        copyToLogFile(CadetLogger::infoToFile, text);
    }

    /** Whether informational output is wanted at the verbosity the console is set to. */
    private static boolean isAtLeastNormalVerbosity() {
        return ConfiguredUi.section().getVerbosityLevel()
               >= UiConfig.VERBOSITY.NORMAL.ordinal();
    }

    public static void printCommand(String text) {
        routeOutput(ConsoleColour.colorize(text, ColorTheme.ColorType.COMMAND));
    }

    public static void printPath(String text) {
        routeOutput(ConsoleColour.colorize(text, ColorTheme.ColorType.PATH));
    }

    public static void printString(String text) {
        routeOutput(ConsoleColour.colorize(text, ColorTheme.ColorType.STRING));
    }

    public static void printAccent1(String text) {
        routeOutput(ConsoleColour.colorize(text, ColorTheme.ColorType.ACCENT1));
    }

    public static void printAccent2(String text) {
        routeOutput(ConsoleColour.colorize(text, ColorTheme.ColorType.ACCENT2));
    }

    public static void printDim(String text) {
        routeOutput(ConsoleColour.colorize(text, ColorTheme.ColorType.DIM));
    }

    public static void printBold(String text) {
        routeOutput(ConsoleColour.colorize(text, ColorTheme.ColorType.BOLD));
    }

    /**
     * Prints the tool's own prose at a readable measure, with no marker in front of it.
     *
     * <p>For a block that is the message rather than a remark about one -- a model's final answer is
     * the case this exists for. It carries no marker because there is nothing to classify it
     * against, and it is wrapped because a paragraph drawn across a wide terminal is hard to read.
     * See {@link ProseMeasure} and {@link MarkedText#readableProse}.</p>
     *
     * @param text the prose
     */
    public static void printProse(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        routeOutput(MarkedText.readableProse(text));
    }

    /**
     * Prints what a command the model ran produced, indented under the step that ran it.
     *
     * <h2>Why it carries no marker of its own</h2>
     *
     * <p>This text was printed by a command, so it already carries that command's markers. Putting
     * another one in front of it produced lines that opened {@code "ℹ ▎ File: ..."} -- two markers
     * for one line -- and buried whatever structure the command had given its own output under a
     * marker that said only "this is output", which is the one thing its position on screen already
     * said. An indent says the same thing and leaves the command's headings, ticks and warnings
     * legible as themselves.</p>
     *
     * <h2>Why not {@link #printCodeBlock}</h2>
     *
     * <p>Captured console output is not source code. A bare fence renders in the interactive shell
     * as a block labelled {@code code} -- a label that says nothing, above text that is not code --
     * and the fence itself is copied along with the text.</p>
     *
     * <h2>Why not {@link #printInfo}</h2>
     *
     * <p>That one is suppressed below normal verbosity. A step's own diagnosis of what went wrong
     * leads this block, so dropping it at low verbosity leaves a failed step reported by nothing but
     * its line count.</p>
     *
     * <h2>Why it is marked as program output</h2>
     *
     * <p>The text is what a command printed, so the shell must not read it as Markdown. Where the
     * shell reads the markers of {@link ProgramOutput}, the block is sent between them.</p>
     *
     * @param text what the step or command produced
     */
    public static void printOutputBlock(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        if (!ProgramOutput.isSupported()) {
            routeOutput(ConsoleColour.colorize(MarkedText.nestedUnderStep(text),
                                               ColorTheme.ColorType.INFO));
            return;
        }
        routeOutput(ProgramOutput.OPEN);
        try {
            routeOutput(ConsoleColour.colorize(MarkedText.nestedAsProgramOutput(text),
                                               ColorTheme.ColorType.INFO));
        } finally {
            // Closed even when the printing threw, or the rest of the result would be shown as
            // program output.
            routeOutput(ProgramOutput.CLOSE);
        }
    }

    /**
     * Print themed code block.
     *
     * <p>Routed through {@link #routeOutput}, like every other marker. Calling
     * {@link UnifiedOutput} directly and gating only on {@code isColorEnabled()} would make it the
     * one output path with no TUI check, and independent TUI detections and ANSI strippers would
     * then have to agree for it to come out right.</p>
     */
    public static void printCodeBlock(String code) {
        ColorTheme theme = ConsoleColour.themeInUse().orElse(null);
        String     fence = theme == null ? "```" : theme.getDim() + "```" + theme.getReset();
        routeOutput(fence);
        routeOutput(theme == null ? code : theme.getAccent1() + code + theme.getReset());
        routeOutput(fence);
    }

    /**
     * Prints rows as an aligned table; see {@link ConsoleTable}.
     *
     * @param rows the rows; nothing is printed when there are none
     */
    public static void printTable(List<String[]> rows) {
        new ConsoleTable(rows).lines().forEach(ThemedOutputFormatter::routeOutput);
    }

    /**
     * Prints rows as an aligned table whose first row is a header, set in the theme's header colour
     * and followed by a separator; see {@link ConsoleTable}.
     *
     * @param rows the rows, the header first; nothing is printed when there are none
     */
    public static void printTableWithHeader(List<String[]> rows) {
        if (rows.isEmpty()) {
            return;
        }
        ColorTheme theme = ConsoleColour.themeInUse().orElse(null);
        new ConsoleTable(rows).linesWithHeader(theme).forEach(ThemedOutputFormatter::routeOutput);
    }

    /**
     * Strip ANSI color codes from text for TUI display
     */
    private static String stripAnsiCodes(String text) {
        if (text == null) {
            return null;
        }
        // Remove all ANSI escape sequences
        return text.replaceAll("\u001B\\[[;\\d]*[mK]", "")
                  .replaceAll("\u001B\\[[0-9;]*[a-zA-Z]", "")
                  .replaceAll("\\x1B\\[[0-9;]*[mK]", "")
                  .replaceAll("\\x1B\\[[0-9;]*[a-zA-Z]", "")
                  .replaceAll("\\e\\[[0-9;]*[mK]", "")
                  .replaceAll("\\e\\[[0-9;]*[a-zA-Z]", "");
    }
}
