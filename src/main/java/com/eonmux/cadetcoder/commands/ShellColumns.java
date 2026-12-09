package com.eonmux.cadetcoder.commands;

import dev.tamboui.text.CharWidth;

import java.util.ArrayList;
import java.util.List;

/**
 * How the shell fits text into the columns a region has: cutting, wrapping, padding and placing the
 * caret.
 *
 * <h2>Why these are kept apart from drawing</h2>
 *
 * <p>Each is a decision about columns and characters and nothing else, so each can be asked about
 * with plain strings. The console, the two bars, the input line and the help overlay all fit their
 * text with the same handful, and a second copy of any of them is a second answer to the same
 * question.</p>
 *
 * <h2>Why width is measured and not counted</h2>
 *
 * <p>A column is a display measurement and a string index is a count of characters. They agree only
 * for text made entirely of one-column characters, and a shell shows whatever the user typed and
 * whatever a file contains. Cutting by index splits surrogate pairs and miscounts every wide
 * character, which drew half a glyph over the text beside it.</p>
 *
 * <p>Stateless, and so safe to call from any thread.</p>
 */
final class ShellColumns {

    /**
     * The most columns one glyph can occupy.
     *
     * <p>Also the narrowest cut that is certain to take something off a line, which is what stops a
     * wrap into a single column from looping forever on a two-column character.</p>
     */
    private static final int WIDEST_GLYPH_COLUMNS = 2;

    private ShellColumns() {
    }

    /**
     * Truncates to the available columns, by display width.
     *
     * @param text  what to fit
     * @param width the columns available
     * @return the text, cut to fit
     */
    static String clipTo(String text, int width) {
        return width <= 0 ? "" : CharWidth.substringByWidth(text, width);
    }

    /**
     * Word-aware wrap of a single output line, measured in display columns.
     *
     * <h2>Why the fragments are cut by width and not by index</h2>
     *
     * <p>Forty ideographs are forty characters and eighty columns, so a wrap that counted characters
     * handed the paragraph a single fragment twice as wide as the console, and the half of it past
     * the edge was drawn over the region beside it. An index is also free to land between the two
     * halves of a surrogate pair, which is not a character and cannot be drawn at all. Both ends of
     * every fragment are chosen by {@link CharWidth} instead, which counts columns and stops on
     * character boundaries.</p>
     *
     * @param line  the line
     * @param width the columns available
     * @return the fragments, in order; one empty fragment for an empty line
     */
    static List<String> wrapOne(String line, int width) {
        List<String> out = new ArrayList<>();
        if (width <= 0) {
            return out;
        }
        if (line.isEmpty()) {
            out.add("");
            return out;
        }
        int i = 0;
        while (i < line.length()) {
            int end = i + headLength(line.substring(i), width);
            if (end < line.length()) {
                int space = line.lastIndexOf(' ', end - 1);
                if (space > i) {
                    end = space + 1;
                }
            }
            out.add(line.substring(i, end));
            i = end;
        }
        return out;
    }

    /**
     * How many characters of {@code text} fill at most {@code width} columns without one of them
     * being cut in half.
     *
     * <h2>Why the answer is never zero</h2>
     *
     * <p>A single column cannot hold a two-column glyph, and a line that opens with a joiner opens
     * with something that is half of a cluster and belongs to no character of its own. In both cases
     * nothing fits, and a wrap that believed that answer would take nothing off the line and never
     * finish. The first whole character goes out instead, to be clipped where it is drawn rather
     * than to hang the frame.</p>
     *
     * @param text  what is left of the line
     * @param width the columns available
     * @return the length of the leading fragment, always at least one character
     */
    private static int headLength(String text, int width) {
        String head = CharWidth.substringByWidth(text, width);
        if (head.isEmpty()) {
            head = CharWidth.substringByWidth(text, WIDEST_GLYPH_COLUMNS);
        }
        return head.isEmpty() ? Character.charCount(text.codePointAt(0)) : head.length();
    }

    /**
     * A bar with one group at each end and space between them.
     *
     * <h2>Why the right-hand group is the one that survives</h2>
     *
     * <p>Both groups are measured in columns, because a title of wide characters overran a row whose
     * character count said it still had space to spare -- and the padding was worked out from that
     * same count, so the bar came out wider still and the drawing clipped the end of it away. The
     * end it clipped was the right, and the right is where the position counter goes: the one thing
     * on the frame that says which of several results is being looked at. The left-hand group is the
     * region's name, which the reader can see for themselves. So the right is laid out first, and
     * the left is given whatever columns are left over.</p>
     *
     * @param left  the left-hand group
     * @param right the right-hand group
     * @param width the bar's width in columns
     * @return the composed bar, exactly {@code width} columns wide
     */
    static String composeBar(String left, String right, int width) {
        if (width <= 0) {
            return "";
        }
        String tail     = clipTo(right, width);
        int    tailWide = CharWidth.of(tail);
        String head     = clipTo(left, width - tailWide);
        return head + " ".repeat(width - tailWide - CharWidth.of(head)) + tail;
    }

    /**
     * Pads with spaces so a styled run covers the whole width.
     *
     * <p>What the run already covers is counted in columns. Counted in characters, a run holding a
     * wide character was padded as though it were half its size, and the styled background it
     * carries ran on past the rectangle it was drawn into.</p>
     *
     * @param text  what to pad
     * @param width the columns to fill
     * @return the padded text, unchanged when it already reaches
     */
    static String padRightTo(String text, int width) {
        if (width <= 0) {
            return "";
        }
        int filled = CharWidth.of(text);
        return filled >= width ? text : text + " ".repeat(width - filled);
    }

    /**
     * Which screen column the caret sits in on the input line.
     *
     * <h2>Why this is not the caret's index</h2>
     *
     * <p>A column is a display measurement and a caret position is a count of characters, and the
     * two coincide only for text made entirely of one-column characters. Anything else -- a CJK
     * character, an emoji, anything outside the basic plane -- is one caret step and two columns, so
     * taking the index as a column put the cursor to the left of where the text actually was, and
     * drew the ghost completion there with it. The field scrolls once the text outstrips it, which
     * moves the column again.</p>
     *
     * <p>This is the calculation {@code TextInput} makes to decide what to draw, so the caret and
     * the text agree by construction rather than by both being approximately right.</p>
     *
     * @param text  what is in the field
     * @param caret the caret's position in {@code text}, as a character index
     * @param left  the field's leftmost column
     * @param width the field's width in columns
     * @return the column the caret belongs in
     */
    static int cursorColumn(String text, int caret, int left, int width) {
        if (width <= 0) {
            return left;
        }
        String typed  = text == null ? "" : text;
        int    index  = Math.max(0, Math.min(caret, typed.length()));
        int    before = CharWidth.of(typed.substring(0, index));
        // The field scrolls to keep the caret visible once the text before it fills the width.
        int scroll = before >= width ? before - width + 1 : 0;
        return left + (before - scroll);
    }

    /** Text that can be measured, for a value that may not be set. */
    static String nz(String text) {
        return text == null ? "" : text;
    }
}
