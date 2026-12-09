package com.eonmux.cadetcoder.ui;

import java.util.ArrayList;
import java.util.List;

/**
 * Breaks unstyled lines for the shell's Markdown view: code and program output by column, and the
 * CLI's own marked lines by word.
 *
 * <p>Pure, and so safe to call from any thread.</p>
 */
final class PlainLineWrap {

    /**
     * Widest opening marker a continuation line is indented under.
     *
     * <p>{@code "[WARN] "} is the longest of them. Anything wider than this is a sentence that
     * happens to start with a short word, not a marker, and indenting under it would be arbitrary.</p>
     */
    private static final int WIDEST_MARKER = 8;

    private PlainLineWrap() {
    }

    /**
     * Cuts a line into pieces of exactly {@code width} columns, the last one shorter.
     *
     * @param line  the line, never {@code null}
     * @param width the columns per piece
     * @return the pieces; one empty piece for an empty line, none when the width is not positive
     */
    static List<String> hardWrap(String line, int width) {
        List<String> out = new ArrayList<>();
        if (width <= 0) {
            return out;
        }
        if (line.isEmpty()) {
            out.add("");
            return out;
        }
        for (int i = 0; i < line.length(); i += width) {
            out.add(line.substring(i, Math.min(i + width, line.length())));
        }
        return out;
    }

    /**
     * Wraps a line the CLI already marked, hanging its continuations under the marker.
     *
     * <p>Without the hang, the second half of a wrapped message starts in column zero, where the
     * next message's marker is about to go. Two unrelated lines then read as one, and a listing that
     * was aligned on screen loses its column the moment a row is long enough to break.</p>
     *
     * @param line  the marked line, with its marker still on it
     * @param width the columns available
     * @return the pieces, in order
     */
    static List<String> wrapMarked(String line, int width) {
        int marker = markerWidth(line);
        if (marker <= 0 || marker >= width) {
            return wrapPlain(line, width);
        }
        List<String> body = wrapPlain(line.substring(marker), width - marker);
        List<String> out  = new ArrayList<>(body.size());
        String       hang = " ".repeat(marker);
        for (int i = 0; i < body.size(); i++) {
            out.add((i == 0 ? line.substring(0, marker) : hang) + body.get(i));
        }
        return out;
    }

    /**
     * @param line a line that classified as something other than {@code NORMAL}
     * @return the columns its opening marker occupies, the space after it included, or {@code 0}
     *         when nothing on it reads as a marker
     */
    private static int markerWidth(String line) {
        int lead = 0;
        while (lead < line.length() && line.charAt(lead) == ' ') {
            lead++;
        }
        int space = line.indexOf(' ', lead);
        if (space < 0) {
            return 0;
        }
        int width = space + 1;
        return width <= WIDEST_MARKER ? width : 0;
    }

    /** Word-aware wrap used for the CLI semantic-marker passthrough (mirrors the shell's wrapping). */
    private static List<String> wrapPlain(String line, int width) {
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
            int end = breakAfter(line, i, width);
            // stripTrailing: `end` is one PAST the space the line broke on, so the fragment would
            // otherwise carry that space to the end of its rendered row -- invisible on screen, and
            // dragged along by the shell's select-and-copy.
            out.add(line.substring(i, end).stripTrailing());
            i = end;
        }
        return out;
    }

    /** Where the piece starting at {@code start} ends: after its last space, when one fits. */
    private static int breakAfter(String line, int start, int width) {
        int end = Math.min(start + width, line.length());
        if (end < line.length()) {
            int space = line.lastIndexOf(' ', end - 1);
            if (space > start) {
                return space + 1;
            }
        }
        return end;
    }

    /**
     * The run of spaces and tabs a line begins with, as spaces.
     *
     * @param raw the line, which may be {@code null}
     * @return the indent; empty when there is none
     */
    static String leadingIndent(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        int end = 0;
        while (end < raw.length() && (raw.charAt(end) == ' ' || raw.charAt(end) == '\t')) {
            end++;
        }
        return end == 0 ? "" : expandTabs(raw.substring(0, end));
    }

    /**
     * A line with each tab replaced by four spaces.
     *
     * @param s the line
     * @return the line with no tab in it
     */
    static String expandTabs(String s) {
        return s.replace("\t", "    ");
    }
}
