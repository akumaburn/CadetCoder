package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.ColorTheme;

import java.util.List;

/**
 * How one line of a search result is written out.
 *
 * @param lineNumbers whether each line is numbered
 * @param columns     whether each matching line says where in it the pattern matched
 * @param color       whether matches within a line are highlighted
 * @param theme       the theme a highlighted match is coloured with
 */
record GrepLineFormat(boolean lineNumbers, boolean columns, boolean color, ColorTheme theme) {

    /**
     * One result line as it is shown.
     *
     * @param match the line
     * @return its gutter followed by its text
     */
    String rendered(GrepMatch match) {
        return gutter(match) + body(match);
    }

    /**
     * What precedes a result line: its number, and where in it the pattern matched.
     *
     * <p>A colon after the number marks a line the pattern selected; a dash marks a line kept only
     * for what it surrounds. Those are GNU grep's own conventions, so anything that already reads
     * grep output reads this. A surrounding line carries no column, because nothing on it
     * matched.</p>
     */
    private String gutter(GrepMatch match) {
        if (!lineNumbers) {
            return "";
        }
        if (!match.matched()) {
            return String.format("%5d- ", match.lineNumber());
        }
        if (columns && match.column() > 0) {
            return String.format("%5d:%d: ", match.lineNumber(), match.column());
        }
        return String.format("%5d: ", match.lineNumber());
    }

    /** The line itself, with each match in it picked out when this terminal shows colour. */
    private String body(GrepMatch match) {
        List<GrepMatch.Span> spans = match.matchPositions();
        return spans.isEmpty() || !color ? match.line() : highlighted(match.line(), spans);
    }

    private String highlighted(String line, List<GrepMatch.Span> spans) {
        StringBuilder highlighted = new StringBuilder();
        int           lastEnd     = 0;

        for (GrepMatch.Span span : spans) {
            if (!within(span, line)) {
                continue;
            }
            if (span.start() >= lastEnd) {
                highlighted.append(line, lastEnd, span.start());
            }
            highlighted.append(theme.colorize(line.substring(span.start(), span.end()),
                                              ColorTheme.ColorType.ACCENT1));
            lastEnd = Math.max(lastEnd, span.end());
        }
        if (lastEnd < line.length()) {
            highlighted.append(line.substring(lastEnd));
        }
        return highlighted.toString();
    }

    /** Whether a recorded match position still describes somewhere in this line. */
    private static boolean within(GrepMatch.Span span, String line) {
        return span.start() >= 0 && span.start() <= span.end() && span.end() <= line.length();
    }
}
