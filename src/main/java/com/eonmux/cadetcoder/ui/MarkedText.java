package com.eonmux.cadetcoder.ui;

import com.eonmux.cadetcoder.security.SecretRedactor;

import java.util.List;

/**
 * Lays out the text of a console line before it is coloured: its marker, its continuation lines,
 * its wrapping and its indent.
 *
 * <p>Every message is masked here, at the one point each of them is composed. A console that is
 * not masked like the file sinks prints in full the one place a key is most likely to appear -- a
 * provider's own 401 body, quoted back in the error that reports it -- and under the interactive
 * shell that goes on into the transcript that is saved to session.json. A
 * message worth showing a person is worth showing them without their credential in it.</p>
 *
 * <p>Pure apart from reading the terminal width, and thread-safe: it holds no state.</p>
 */
final class MarkedText {

    /** Columns a nested command's output is set in from, to show what it belongs to. */
    private static final String NESTED_INDENT = "  ";

    private static final Glyphs GLYPHS = Glyphs.system();

    private MarkedText() {
    }

    /**
     * Lays out one marked console line (or block).
     *
     * <p>A message is not always a single line -- {@code /theme list} prints its whole listing
     * through one {@code printInfo} call, and a model's answer arrives as a paragraph. Prefixing
     * only the first physical line leaves every following line hanging in column 0, unmarked and
     * unclassifiable. Each continuation line is therefore indented to the column where the first
     * line's text began, so the block reads as one message and {@code OutputLineStyler} sees a
     * consistent shape.</p>
     *
     * <p>A blank message is how callers ask for a blank line between two blocks, and marking it
     * produces a line holding a marker, a space and nothing else -- a stray bullet in the output and
     * a line of trailing whitespace in anything that copies it. It is laid out as nothing.</p>
     *
     * <p>The closer belongs to the FIRST line, not the block. A header is a single line by
     * convention, but nothing enforces that, and closing the block on its last line renders a
     * two-line ASCII header as "=== line one" / "    line two ===" -- delimiters that do not wrap
     * anything and that OutputLineStyler would not classify.</p>
     *
     * @param marker the opening marker glyph (or bracketed word); empty for the unmarked form,
     *               which has no indent to line continuation lines up under
     * @param text   the message, which may contain newlines
     * @param closer the closing delimiter, empty unless the ASCII fallback needs one
     * @return the laid-out block, not yet coloured; empty for a blank message
     */
    static String compose(String marker, String text, String closer) {
        String body = text == null ? "" : SecretRedactor.redact(text);
        if (body.isEmpty()) {
            return "";
        }
        String   opening      = marker.isEmpty() ? "" : marker + " ";
        String[] lines        = body.split("\n", -1);
        int      last         = withoutTrailingBlanks(lines);
        boolean  fenced       = containsFence(lines, last);
        String   continuation = fenced && !opening.isEmpty() ? opening : " ".repeat(opening.length());
        int      width        = fenced || !closer.isEmpty() ? TerminalWidth.UNKNOWN : proseWidth();

        StringBuilder out = new StringBuilder();
        appendWrapped(out, opening, lines[0] + closer, width);
        for (int i = 1; i < last; i++) {
            out.append('\n');
            appendWrapped(out, continuation, lines[i], width);
        }
        return out.toString();
    }

    /**
     * How many of the lines to keep, leaving out the empty ones a trailing newline produces.
     *
     * <p>A message that ends in a newline has an empty final element after the split. Emitting it
     * would append a line consisting of nothing but the continuation indent -- invisible in the
     * terminal, but a line of trailing whitespace in anything that copies or logs the output.</p>
     */
    private static int withoutTrailingBlanks(String[] lines) {
        int last = lines.length;
        while (last > 1 && lines[last - 1].isEmpty()) {
            last--;
        }
        return last;
    }

    /**
     * The columns a marked block of prose is wrapped to.
     *
     * <p>Soft wrapping is off for a fenced block (its content is code, and a break inside a line of
     * it is a change to the code) and for a closed one (the ASCII header's trailing delimiter
     * belongs at the end of the text it encloses, which a wrap would move into the middle of the
     * message). Everything else is prose, and prose that runs past the edge is wrapped by the
     * terminal wherever the edge falls -- mid-word, and back at column zero.</p>
     *
     * <p>A message containing a Markdown fence gets the marker on EVERY line instead of an indent.
     * Indenting is the better look, but it is unsound here. The marker on the first line hides a
     * fence that opens the message, while the fence that CLOSES it survives the indent and is then
     * read as an opening fence -- so everything printed afterwards, including other commands'
     * output, is swallowed into a code block. Marking every line makes all of them inert (a fence
     * must start its line to count), which cannot unbalance anything.</p>
     */
    private static int proseWidth() {
        return ProseMeasure.fit(TerminalWidth.columns());
    }

    /**
     * Appends one logical line under {@code prefix}, broken to {@code width} if there is one.
     *
     * <p>The prefix is written once and its width is reserved on every piece, so a wrapped message
     * lines up under the first character of its own text rather than under its marker.</p>
     */
    private static void appendWrapped(StringBuilder out, String prefix, String line, int width) {
        List<String> pieces = ProseWrap.wrap(line, width - prefix.length());
        out.append(prefix).append(pieces.get(0));
        String hang = " ".repeat(prefix.length());
        for (int at = 1; at < pieces.size(); at++) {
            out.append('\n').append(hang).append(pieces.get(at));
        }
    }

    /**
     * Whether a message holds a Markdown code fence on any of its lines.
     *
     * @param text the message; {@code null} and empty hold none
     * @return whether any line opens or closes a fence
     */
    static boolean carriesFence(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        String[] lines = text.split("\n", -1);
        return containsFence(lines, lines.length);
    }

    /** Whether any of the first {@code count} lines opens or closes a Markdown code fence. */
    private static boolean containsFence(String[] lines, int count) {
        for (int i = 0; i < count; i++) {
            String stripped = lines[i].stripLeading();
            if (stripped.startsWith("```") || stripped.startsWith("~~~")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Lays out the tool's own prose at a readable measure, with no marker in front of it.
     *
     * <p>A block holding a Markdown fence is left as it stands. Its content is code, and a break
     * inside a line of code is a change to the code.</p>
     *
     * @param text the prose, neither {@code null} nor empty
     * @return the masked text, wrapped unless it holds a fence
     */
    static String readableProse(String text) {
        String[] lines = SecretRedactor.redact(text).split("\n", -1);
        if (containsFence(lines, lines.length)) {
            return String.join("\n", lines);
        }
        int           width = proseWidth();
        StringBuilder out   = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                out.append('\n');
            }
            out.append(String.join("\n", ProseWrap.wrap(lines[i], width)));
        }
        return out.toString();
    }

    /**
     * Sets a captured block in from the left margin, under the step that produced it.
     *
     * <p>A block holding a Markdown fence is marked on every line instead. An indent does not stop
     * a fence counting -- a renderer strips leading space before it looks -- so an odd number of
     * fences in captured output would pair with the next one printed and swallow everything
     * between them. A marker at the start of the line makes each of them inert.</p>
     *
     * @param text the captured output
     * @return the block to print, with every non-empty line prefixed
     */
    static String nestedUnderStep(String text) {
        return nested(text, GLYPHS.infoMarker() + " ");
    }

    /**
     * Sets a captured block in from the left margin, for printing between the markers of
     * {@link ProgramOutput}. Inside program output no fence counts, so the indent is enough.
     *
     * @param text the captured output
     * @return the block to print, with every non-empty line indented
     */
    static String nestedAsProgramOutput(String text) {
        return nested(text, NESTED_INDENT);
    }

    /**
     * Prefixes every line of a captured block.
     *
     * <p>A block ending in a newline splits to an empty last element, and that element is dropped;
     * an empty line inside the block stays empty. Prefixing either would emit a line of nothing but
     * whitespace, invisible on screen and carried along by a copy.</p>
     */
    private static String nested(String text, String prefixWhenFenced) {
        String[]      lines  = SecretRedactor.redact(text).split("\n", -1);
        int           last   = withoutTrailingBlanks(lines);
        String        prefix = containsFence(lines, last) ? prefixWhenFenced : NESTED_INDENT;
        StringBuilder out    = new StringBuilder();
        for (int i = 0; i < last; i++) {
            if (i > 0) {
                out.append('\n');
            }
            out.append(lines[i].isEmpty() ? "" : prefix + lines[i]);
        }
        return out.toString();
    }
}
