package com.eonmux.cadetcoder.ui;


import java.util.List;

/**
 * What the rest of the tool prints through.
 *
 * <h2>Why it only forwards</h2>
 *
 * <p>Every call here goes to {@link ThemedOutputFormatter}, which owns the theme, the glyphs and
 * the routing to a terminal or to the shell's transcript. A colour decision taken in two places is
 * a decision that will eventually be taken two ways, so none is taken here.</p>
 *
 * <p>Thread-safe, as {@link ThemedOutputFormatter} is: it holds no state.</p>
 */
public final class OutputFormatter {

    private OutputFormatter() {
    }

    /** Prints a header line; see {@link ThemedOutputFormatter#printHeader}. */
    public static void printHeader(String text) {
        ThemedOutputFormatter.printHeader(text);
    }

    /** Opens a new iteration of an agentic run; see {@link ThemedOutputFormatter#printIteration}. */
    public static void printIteration(String text) {
        ThemedOutputFormatter.printIteration(text);
    }

    /** Prints a sub-header line; see {@link ThemedOutputFormatter#printSubheader}. */
    public static void printSubheader(String text) {
        ThemedOutputFormatter.printSubheader(text);
    }

    /** Prints a success notice; see {@link ThemedOutputFormatter#printSuccess}. */
    public static void printSuccess(String text) {
        ThemedOutputFormatter.printSuccess(text);
    }

    /** Prints a warning; see {@link ThemedOutputFormatter#printWarning}. */
    public static void printWarning(String text) {
        ThemedOutputFormatter.printWarning(text);
    }

    /** Prints an error; see {@link ThemedOutputFormatter#printError}. */
    public static void printError(String text) {
        ThemedOutputFormatter.printError(text);
    }

    /** Prints a fenced code block; see {@link ThemedOutputFormatter#printCodeBlock}. */
    public static void printCodeBlock(String code) {
        ThemedOutputFormatter.printCodeBlock(code);
    }

    /** Text a command produced: marked as information, never suppressed, never fenced. */
    public static void printOutputBlock(String text) {
        ThemedOutputFormatter.printOutputBlock(text);
    }

    /**
     * Prints rows as an aligned table whose first row is a header, set apart and followed by a
     * separator.
     *
     * @param rows the rows; nothing is printed when there are none
     */
    public static void printTableWithHeader(List<String[]> rows) {
        ThemedOutputFormatter.printTableWithHeader(rows);
    }

    /** Prints a notice, subject to the verbosity setting; see {@link ThemedOutputFormatter#printInfo}. */
    public static void printInfo(String snippet) {
        ThemedOutputFormatter.printInfo(snippet);
    }

    /** Prints a line with no marker, colour or wrapping: content the caller has already shaped. */
    public static void println(String text) {
        ThemedOutputFormatter.routeOutput(text);
    }

    /** Prints prose at a readable measure; see {@link ThemedOutputFormatter#printProse}. */
    public static void printProse(String text) {
        ThemedOutputFormatter.printProse(text);
    }

    /** Prints without a trailing newline. */
    public static void print(String text) {
        UnifiedOutput.print(text);
    }

    /** Prints an empty line. */
    public static void println() {
        UnifiedOutput.println();
    }

    /** Prints {@code String.format}-style. */
    public static void printf(String format, Object... args) {
        UnifiedOutput.printf(format, args);
    }
}
