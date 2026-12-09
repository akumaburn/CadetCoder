package com.eonmux.cadetcoder.ui;

import dev.tamboui.style.Style;
import dev.tamboui.text.Line;
import dev.tamboui.text.Span;

import java.util.ArrayList;
import java.util.List;

/**
 * Breaks styled runs into lines of a given width, at spaces, keeping each run's style and link.
 *
 * <p>A word wider than a whole line is split across lines rather than left to overflow, and a line
 * the break created never begins with the space it broke on. Every line after the first opens with
 * the continuation indent, so a list item or a heading hangs under its own text.</p>
 *
 * <p>Not thread-safe: one instance breaks one block at a time.</p>
 */
final class StyledLineBreaker {

    private static final String SPACE = " ";

    private final int    width;
    private final String contIndent;
    private final Style  normal;

    private List<Line> lines;
    private List<Span> current;
    private int        avail;
    private int        used;
    private boolean    lineStart;

    /**
     * @param width      the columns each line may take
     * @param contIndent what every line after the first opens with
     * @param normal     the style of the spaces and the indent
     */
    StyledLineBreaker(int width, String contIndent, Style normal) {
        this.width      = width;
        this.contIndent = contIndent;
        this.normal     = normal;
    }

    /**
     * Breaks one block.
     *
     * @param runs        the block's runs, in order
     * @param firstPrefix what the first line opens with
     * @return the lines, always at least one
     */
    List<Line> breakLines(List<StyledRun> runs, List<Span> firstPrefix) {
        int prefixWidth = 0;
        for (Span span : firstPrefix) {
            prefixWidth += span.width();
        }
        lines     = new ArrayList<>();
        current   = new ArrayList<>(firstPrefix);
        avail     = Math.max(1, width - prefixWidth);
        used      = 0;
        lineStart = true;
        for (StyledRun run : runs) {
            for (String piece : pieces(run.text())) {
                if (SPACE.equals(piece)) {
                    space();
                } else {
                    word(piece, run);
                }
            }
        }
        lines.add(Line.from(current));
        return lines;
    }

    /** A space between words: dropped at the start of a line, and a break when the line is full. */
    private void space() {
        if (lineStart) {
            return;
        }
        if (used + 1 > avail) {
            startLine();
            return;
        }
        current.add(span(SPACE, normal, null));
        used++;
    }

    private void word(String word, StyledRun run) {
        if (word.length() > avail && lineStart) {
            split(word, run);
            return;
        }
        if (used + word.length() > avail) {
            startLine();
        }
        current.add(span(word, run.style(), run.href()));
        used     += word.length();
        lineStart = false;
    }

    /** A single word longer than the line, hard-split across lines. */
    private void split(String word, StyledRun run) {
        int pos = 0;
        while (pos < word.length()) {
            int take = Math.min(avail, word.length() - pos);
            current.add(span(word.substring(pos, pos + take), run.style(), run.href()));
            pos      += take;
            used     += take;
            lineStart = false;
            if (pos < word.length()) {
                startLine();
            }
        }
    }

    private void startLine() {
        lines.add(Line.from(current));
        current = new ArrayList<>();
        if (!contIndent.isEmpty()) {
            current.add(Span.styled(contIndent, normal));
        }
        avail     = Math.max(1, width - contIndent.length());
        used      = 0;
        lineStart = true;
    }

    private static Span span(String text, Style style, String href) {
        Span span = Span.styled(text, style);
        return href == null ? span : span.hyperlink(href);
    }

    /** Each single space, and each maximal run of non-space characters, as its own piece. */
    private static List<String> pieces(String text) {
        List<String> pieces = new ArrayList<>();
        int i = 0;
        while (i < text.length()) {
            int end = i + 1;
            if (text.charAt(i) != ' ') {
                while (end < text.length() && text.charAt(end) != ' ') {
                    end++;
                }
            }
            pieces.add(text.substring(i, end));
            i = end;
        }
        return pieces;
    }
}
