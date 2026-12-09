package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.Glyphs;
import com.eonmux.cadetcoder.ui.TuiTheme;

import dev.tamboui.style.Style;
import dev.tamboui.text.CharWidth;
import dev.tamboui.text.Line;
import dev.tamboui.text.Span;

import java.util.ArrayList;
import java.util.List;

/**
 * The headings the console draws: its own row, the line that introduces each result in the live
 * stream, and the title of a result that has been focused.
 *
 * <p>Kept apart from the drawing because each is arithmetic about columns and marks, and arithmetic
 * that lives inside a renderer can only be checked by starting a terminal.</p>
 *
 * <p>Immutable, and so safe to share between threads.</p>
 */
final class ShellHeadings {

    /** What the shell prefixes a submitted line with when it records it. */
    private static final String ECHO_MARKER = "> ";

    private final Glyphs glyphs;

    /**
     * @param glyphs the marks this terminal can draw
     */
    ShellHeadings(Glyphs glyphs) {
        this.glyphs = glyphs;
    }

    /**
     * The console's heading row: what the region is on the left, where you are in it on the right.
     *
     * <h2>Why the corner rather than the bottom line</h2>
     *
     * <p>"Following the tail", "scrolled back 40%" and "focused on result 3 of 7" are statements
     * about the console, and they were made a line below it and at the opposite end of the screen
     * from the text they describe. The corner of the region they belong to is where they are looked
     * for, and it leaves the bottom line to the keys alone.</p>
     *
     * @param title  the region's name, already spaced
     * @param corner where you are in it, or empty
     * @param width  the columns the row has
     * @return the row's text
     */
    static String headingRow(String title, String corner, int width) {
        String right = corner == null || corner.isBlank() ? "" : corner.strip() + " ";
        return ShellColumns.composeBar(ShellColumns.clipTo(title, width), right, width);
    }

    /**
     * The heading that introduces a result in the live stream, e.g. {@code ✓ > add a TLDR section}.
     *
     * <h2>Why the request is on the heading rather than under it</h2>
     *
     * <p>In both places, a heading carrying the request cut short and a first line echoing it in
     * full open every result with the same sentence twice, once truncated -- and with the
     * truncated copy wearing the status mark, neither line can be dropped without losing
     * something. So they are one line: the mark, and the request as it was typed, wrapped rather
     * than cut. The echo is consumed from the body by
     * {@link ShellConsoleRenderer#bodyLines}, so a copied transcript still carries the request
     * exactly once.</p>
     *
     * <p>Every result gets one, including the first in the transcript. Only the blank line above it
     * is skipped there, because there is nothing yet to be separated from.</p>
     *
     * @param seg          the result being introduced
     * @param width        the columns the console has
     * @param theme        what colours it
     * @param spinnerFrame which phase a running mark is on
     * @return the heading's lines, in order
     */
    List<Line> resultHeading(ShellTranscript.Snapshot seg, int width, TuiTheme theme,
                             int spinnerFrame) {
        Style accentStyle = ShellWidgets.nonNull(theme == null ? null : theme.getAccent1());
        if (width <= 0) {
            return List.of();
        }
        List<Line> heading = new ArrayList<>();
        for (String piece : headingText(statusMark(seg.status(), spinnerFrame), echoedRequest(seg),
                                        width)) {
            heading.add(Line.from(List.of(Span.styled(piece, accentStyle))));
        }
        return heading;
    }

    /**
     * The heading's text, before anything is coloured or drawn.
     *
     * <h2>Why the continuations are wrapped to their own width</h2>
     *
     * <p>Every line after the first is indented under the request rather than under the mark, so
     * the status column stays a column. That indent is part of the row, so those lines have fewer
     * columns for the request than the first line has. Wrapping the whole heading to the console's
     * width and indenting the fragments afterwards gave each of them more text than would fit, and
     * the indent's worth of characters at the end was clipped off -- off a heading which, since the
     * echo below it was dropped, is the only place the request is written down at all.</p>
     *
     * @param mark    the status mark and its trailing space, which may be empty
     * @param request the request as it was submitted, which may be empty
     * @param width   the columns the console has
     * @return the lines to draw, in order; empty when there is nothing to say
     */
    static List<String> headingText(String mark, String request, int width) {
        if (width <= 0) {
            return List.of();
        }
        String lead = mark == null ? "" : mark;
        String said = request == null ? "" : request;
        if (said.isEmpty()) {
            String label = lead.strip();
            return label.isEmpty() ? List.of() : List.of(ShellColumns.clipTo(label, width));
        }
        int          indent = Math.min(CharWidth.of(lead), Math.max(0, width - 1));
        String       whole  = lead + said;
        String       first  = ShellColumns.wrapOne(whole, width).get(0);
        List<String> pieces = new ArrayList<>();
        pieces.add(first);
        String rest = whole.substring(first.length()).stripLeading();
        if (!rest.isEmpty()) {
            for (String piece : ShellColumns.wrapOne(rest, width - indent)) {
                pieces.add(" ".repeat(indent) + piece);
            }
        }
        return pieces;
    }

    /**
     * The title of a result that fills the console: its kind, its status, its name and which of how
     * many it is.
     *
     * @param focused      the result
     * @param position     which of how many it is, e.g. {@code 3/7}
     * @param spinnerFrame which phase a running mark is on
     * @return the title, spaced for a heading row
     */
    String focusedTitle(ShellTranscript.Snapshot focused, String position, int spinnerFrame) {
        String kindMark = focused.kind() == ShellTranscript.Kind.SECTION
                          ? glyphs.sectionMark() + " " : "";
        return " " + glyphs.focusMark() + " " + kindMark
               + statusMark(focused.status(), spinnerFrame)
               + ShellLabels.safeTitle(focused.title(), glyphs.ellipsis())
               + "  (" + position + ") ";
    }

    /**
     * The mark that says how a result ended, or that it has not.
     *
     * @param status       the result's state, or {@code null} when it has none
     * @param spinnerFrame which phase a running mark is on
     * @return the mark and a trailing space, or empty when nothing is worth marking
     */
    String statusMark(ShellTranscript.Status status, int spinnerFrame) {
        if (status == null) {
            return "";
        }
        return switch (status) {
            case OK -> glyphs.ok() + " ";
            case ERROR -> glyphs.error() + " ";
            case RUNNING -> glyphs.spinner(spinnerFrame) + " ";
            case NONE -> "";
        };
    }

    /**
     * The line a result echoes its own request on, if it has one.
     *
     * <p>Read from the segment's first line rather than from its title, because the title is the
     * shortened form and this is the verbatim one. Falls back to the title for a restored session
     * whose echo has scrolled out of the segment's buffer.</p>
     *
     * @param seg the result
     * @return the request as it was submitted, or the empty string when the result has none
     */
    private static String echoedRequest(ShellTranscript.Snapshot seg) {
        String echo = echoLine(seg);
        if (echo != null) {
            return echo.strip();
        }
        String title = seg.title();
        return title == null ? "" : ECHO_MARKER + title.strip();
    }

    /**
     * Whether a result opens with the verbatim echo of its request.
     *
     * @param seg the result
     * @return whether its first line is the echo
     */
    static boolean opensWithEcho(ShellTranscript.Snapshot seg) {
        return echoLine(seg) != null;
    }

    /**
     * The verbatim echo at the head of a result, or {@code null} when it has none.
     *
     * @param seg the result
     * @return the echo line as it was recorded
     */
    private static String echoLine(ShellTranscript.Snapshot seg) {
        if (seg.kind() != ShellTranscript.Kind.COMMAND || seg.lines().isEmpty()) {
            return null;
        }
        String first = seg.lines().get(0);
        return first != null && first.stripLeading().startsWith(ECHO_MARKER) ? first : null;
    }
}
