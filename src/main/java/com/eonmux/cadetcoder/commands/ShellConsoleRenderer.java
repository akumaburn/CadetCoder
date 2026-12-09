package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.CollapsedOutput;
import com.eonmux.cadetcoder.ui.Glyphs;
import com.eonmux.cadetcoder.ui.MarkdownRenderer;
import com.eonmux.cadetcoder.ui.TextSelectionModel;
import com.eonmux.cadetcoder.ui.TuiTheme;

import dev.tamboui.layout.Rect;
import dev.tamboui.style.Style;
import dev.tamboui.terminal.Frame;
import dev.tamboui.text.Line;
import dev.tamboui.widgets.block.Block;

import java.util.ArrayList;
import java.util.List;

/**
 * Draws the console: the live transcript, or whichever single result or worker has been focused.
 *
 * <h2>Why the console draws itself somewhere other than the shell</h2>
 *
 * <p>Painting the console is the largest single thing the shell would do and the least to do with
 * the rest of it. It reads three collaborators -- the transcript, where the console is scrolled to, and
 * the glyph set -- and writes only into the frame it is handed, so it has no business sharing a
 * class with command execution, history, the clipboard and the process's output routing. Background
 * work, and the shape every focused region shares, is drawn by {@link ShellPaneRenderer}; the
 * headings by {@link ShellHeadings}; a selection by {@link ShellSelectionHighlight}.</p>
 *
 * <h2>Why the mode flags arrive per frame instead of being held</h2>
 *
 * <p>A selection, select mode and the spinner's phase change between frames and are owned by whoever
 * handles input. Held here they would be a second copy that is right only until the next keystroke;
 * passed in as a {@link View} they are the values the frame is being drawn from, and the renderer
 * keeps no state that can disagree with the shell's.</p>
 */
final class ShellConsoleRenderer {

    private final ShellTranscript         transcript;
    private final ShellConsoleView        console;
    private final Glyphs                  glyphs;
    private final ShellPaneRenderer       panes;
    private final ShellHeadings           headings;
    private final ShellSelectionHighlight highlight;

    /**
     * @param transcript what has been printed, oldest first
     * @param console    where the console is scrolled to and what is focused
     * @param glyphs     the marks this terminal can draw
     */
    ShellConsoleRenderer(ShellTranscript transcript, ShellConsoleView console, Glyphs glyphs) {
        this.transcript = transcript;
        this.console    = console;
        this.glyphs     = glyphs;
        this.panes      = new ShellPaneRenderer(console, glyphs);
        this.headings   = new ShellHeadings(glyphs);
        this.highlight  = new ShellSelectionHighlight(console);
    }

    /**
     * What the console looks like this frame, beyond what the transcript and the scroll position
     * already say.
     *
     * @param selection    the cells a drag has selected, if any
     * @param selectMode   whether the mouse has been given over to selecting
     * @param spinnerFrame which phase a running mark is on
     * @param corner       where you are in the console, for the heading's right-hand end
     */
    record View(TextSelectionModel selection, boolean selectMode, int spinnerFrame, String corner) {
    }

    /**
     * Which of a segment's lines a view draws.
     *
     * <p>Command output arrives collapsed. The live stream leaves it out, because a run of a dozen
     * commands is followed by reading what each one DID rather than what each one printed; opening
     * the result shows all of it. See {@link CollapsedOutput}.</p>
     */
    enum Body {
        /** The live stream, for a segment with no heading of its own. */
        LIVE,
        /** The live stream, under a result heading that already carries the request line. */
        LIVE_UNDER_HEADING,
        /** A focused result, which shows what the live stream leaves out. */
        FOCUSED;

        private boolean expanded() {
            return this == FOCUSED;
        }

        private boolean headingCarriesTheEcho() {
            return this == LIVE_UNDER_HEADING;
        }
    }

    /**
     * What a segment body is drawn with: the Markdown renderer, the theme it styles from, and the
     * columns it wraps to.
     */
    private record Pen(MarkdownRenderer markdown, TuiTheme theme, int width) {
    }

    /**
     * The live transcript as rendered lines, with the segment that owns each one.
     *
     * @param lines  the rendered lines, in order
     * @param owners the id of the segment each line belongs to
     */
    private record Document(List<Line> lines, List<Integer> owners) {
    }

    /**
     * Draws the console into one region.
     *
     * @param frame the frame being built
     * @param rect  the region the console occupies
     * @param theme the active theme
     * @param view  the mode flags for this frame
     */
    void render(Frame frame, Rect rect, TuiTheme theme, View view) {
        if (console.isFocused() && renderFocused(frame, rect, theme, view)) {
            return;
        }
        renderLiveTranscript(frame, rect, theme, view);
    }

    private void renderLiveTranscript(Frame frame, Rect rect, TuiTheme theme, View view) {
        Style borderStyle = ShellWidgets.nonNull(theme == null ? null : theme.getWindowBorder());
        Style windowStyle = ShellWidgets.nonNull(theme == null ? null : theme.getWindowBackground());
        Style normalStyle = ShellWidgets.nonNull(theme == null ? null : theme.getTextNormal());

        List<Rect> region = ShellWidgets.titledRegion(rect);
        ShellWidgets.sectionTitle(frame, region.get(0),
                ShellHeadings.headingRow(consoleTitle(view), view.corner(), region.get(0).width()),
                borderStyle);

        Block block = ShellWidgets.consoleBlock(windowStyle);
        Rect  content  = region.get(1);
        Rect  textArea = block.inner(content);
        console.setViewportHeight(textArea.height());

        Document document = document(new Pen(new MarkdownRenderer(theme, glyphs), theme,
                                             textArea.width()), view);
        int scroll = console.resolveScroll(document.lines().size(), textArea.height());
        publish(document, textArea, scroll);

        frame.renderWidget(ShellWidgets.paragraph(document.lines(), block, normalStyle, scroll),
                           content);
        highlight.paint(frame, textArea, theme, view.selection());
    }

    /**
     * Every segment shown, each result under its heading and separated from the one before by a
     * blank line.
     */
    private Document document(Pen pen, View view) {
        List<Line>    lines    = new ArrayList<>();
        List<Integer> owners   = new ArrayList<>();
        boolean       firstSeg = true;
        for (ShellTranscript.Snapshot seg : transcript.snapshot()) {
            boolean isResult = seg.kind() == ShellTranscript.Kind.COMMAND;
            List<Line> drawn = new ArrayList<>();
            if (isResult && !firstSeg) {
                drawn.add(Line.empty());
            }
            if (isResult) {
                // The heading belongs to the result it introduces.
                drawn.addAll(headings.resultHeading(seg, pen.width(), pen.theme(),
                                                    view.spinnerFrame()));
            }
            firstSeg = false;
            drawn.addAll(bodyOf(seg, isResult ? Body.LIVE_UNDER_HEADING : Body.LIVE, pen));
            lines.addAll(drawn);
            for (int k = 0; k < drawn.size(); k++) {
                owners.add(seg.id());
            }
        }
        return new Document(lines, owners);
    }

    /**
     * Publishes the row-to-segment map, for click-to-focus, with the raw text of every rendered
     * line, so a drag selection can be extracted for copying.
     */
    private void publish(Document document, Rect textArea, int scroll) {
        int[] ids = new int[document.owners().size()];
        for (int k = 0; k < ids.length; k++) {
            ids[k] = document.owners().get(k);
        }
        List<String> raw = new ArrayList<>(document.lines().size());
        for (Line ln : document.lines()) {
            raw.add(ln.rawContent());
        }
        console.publish(new ShellHitMap(raw, ids, textArea.top(), textArea.left(), textArea.width(),
                                        textArea.height(), scroll));
    }

    /** Console heading: the region's name, plus a hint while in select mode. */
    private String consoleTitle(View view) {
        if (view.selectMode()) {
            return " Console " + glyphs.dash() + " SELECT MODE ";
        }
        return " Console ";
    }

    /**
     * A segment's body lines: system chrome (welcome, history) keeps the simple marker-based
     * styling; command and sub-agent results are rendered as Markdown.
     */
    private static List<Line> bodyOf(ShellTranscript.Snapshot seg, Body body, Pen pen) {
        List<String> lines = bodyLines(seg, body);
        if (seg.kind() == ShellTranscript.Kind.SYSTEM) {
            List<Line> out = new ArrayList<>();
            ShellWidgets.styledLines(out, lines, pen.theme(), pen.width());
            return out;
        }
        return pen.markdown().render(lines, pen.width());
    }

    /**
     * The lines of a segment that this view draws.
     *
     * @param seg  the segment
     * @param body which view is drawing it: the live stream leaves out collapsed output and, under a
     *             result heading, the request line the heading already carries
     * @return the lines, in order
     */
    static List<String> bodyLines(ShellTranscript.Snapshot seg, Body body) {
        List<String> lines = body.expanded() ? CollapsedOutput.expanded(seg.lines())
                                             : CollapsedOutput.visible(seg.lines());
        if (body.headingCarriesTheEcho() && ShellHeadings.opensWithEcho(seg) && !lines.isEmpty()) {
            return lines.subList(1, lines.size());
        }
        return lines;
    }

    /**
     * Draws whatever is focused: a piece of background work, or one result.
     *
     * @return {@code false}, so the caller falls back to the live transcript, when what was focused
     *         no longer exists
     */
    private boolean renderFocused(Frame frame, Rect rect, TuiTheme theme, View view) {
        if (console.focusedPane() != null && panes.render(frame, rect, theme, view)) {
            return true;
        }
        List<ShellTranscript.Snapshot> snap = transcript.snapshot();
        for (int i = 0; i < snap.size(); i++) {
            if (snap.get(i).id() == console.focusedSegment()) {
                String position = (i + 1) + "/" + snap.size();
                panes.drawFocused(frame, rect, theme,
                                  focusedResult(snap.get(i), position, theme, view));
                return true;
            }
        }
        console.loseFocus();
        return false;
    }

    /**
     * One result filling the console, headed by its status, its title and which of how many it is.
     *
     * @param focused  the result
     * @param position which of how many segments it is, e.g. {@code 3/7}
     * @param theme    the active theme
     * @param view     the frame's mode flags
     * @return what the focused region shows
     */
    private ShellPaneRenderer.Pane focusedResult(ShellTranscript.Snapshot focused, String position,
                                                 TuiTheme theme, View view) {
        String title = headings.focusedTitle(focused, position, view.spinnerFrame());
        return new ShellPaneRenderer.Pane(
                width -> ShellHeadings.headingRow(title, view.corner(), width),
                width -> bodyOf(focused, Body.FOCUSED,
                                new Pen(new MarkdownRenderer(theme, glyphs), theme, width)));
    }
}
