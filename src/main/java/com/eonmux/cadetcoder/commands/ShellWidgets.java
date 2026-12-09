package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.Glyphs;
import com.eonmux.cadetcoder.ui.OutputLineStyler;
import com.eonmux.cadetcoder.ui.TuiTheme;

import dev.tamboui.layout.Constraint;
import dev.tamboui.layout.Layout;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.Overflow;
import dev.tamboui.style.Style;
import dev.tamboui.terminal.Frame;
import dev.tamboui.text.Line;
import dev.tamboui.text.Text;
import dev.tamboui.widgets.block.Block;
import dev.tamboui.widgets.block.BorderType;
import dev.tamboui.widgets.block.Borders;
import dev.tamboui.widgets.paragraph.Paragraph;

import java.util.List;

/**
 * The pieces every region of the shell is drawn from: its chrome, its bars, and the way a region is
 * divided into rows.
 *
 * <h2>Why these are here and not on the shell</h2>
 *
 * <p>As private members of the shell, whose constructor takes over the process's output routing,
 * none of them could be drawn into a test frame. They are also shared: the console, the
 * two bars, the input line and the help overlay all draw from the same handful, and a second copy of
 * any of them is a second answer to the same question. What fits into how many columns is decided
 * by {@link ShellColumns}.</p>
 *
 * <p>Stateless, and so safe to call from any thread.</p>
 */
final class ShellWidgets {

    private ShellWidgets() {
    }

    /**
     * Chrome for the console: a titled rule above the content and nothing down the sides.
     *
     * <p>A full box puts a vertical border character at the start and end of every row. The shell's
     * own drag-selection reads the text area and skips them, but the terminal's does not: anyone who
     * selects with their own terminal, over SSH or out of habit, copies whatever occupies the
     * screen, so every copied line arrived wrapped in box-drawing characters. The top rule carries
     * the title and separates the region; the sides only cost the reader.</p>
     *
     * @param windowStyle the region's background
     * @return the block
     */
    static Block consoleBlock(Style windowStyle) {
        return Block.builder()
                .borders(Borders.NONE)
                .style(windowStyle)
                .build();
    }

    /**
     * Chrome for a modal overlay, which keeps a full box: it floats over the transcript, so it needs
     * edges to read as a panel, and it is not something anyone copies out.
     *
     * @param title       the panel's heading, already spaced
     * @param borderStyle the edge style
     * @param windowStyle the panel's background
     * @param glyphs      the marks this terminal can draw, which decide whether corners are rounded
     * @return the block
     */
    static Block overlayBlock(String title, Style borderStyle, Style windowStyle, Glyphs glyphs) {
        return Block.builder()
                .title(title)
                .borders(Borders.ALL)
                .borderType(glyphs.roundedBorders() ? BorderType.ROUNDED : BorderType.PLAIN)
                .borderStyle(borderStyle)
                .style(windowStyle)
                .build();
    }

    /**
     * Splits a region into its one-row top -- a heading, or a divider -- and the rest.
     *
     * @param rect the whole region
     * @return the first row, then everything below it
     */
    static List<Rect> titledRegion(Rect rect) {
        return Layout.vertical().constraints(Constraint.length(1), Constraint.fill()).split(rect);
    }

    /**
     * Splits a region into a divider, a heading row, and the content beneath them.
     *
     * @param rect the whole region
     * @return the divider row, the heading row, then the content
     */
    static List<Rect> dividedRegion(Rect rect) {
        return Layout.vertical()
                .constraints(Constraint.length(1), Constraint.length(1), Constraint.fill())
                .split(rect);
    }

    /**
     * Draws a region's heading: its name on one row, with no border and no rule.
     *
     * <p>Takes the place of the widget border a titled block would draw. A border spans the
     * terminal on every edge it is given, and a selection copies those characters along with the
     * text.</p>
     *
     * @param frame the frame being built
     * @param rect  the single row the heading occupies
     * @param title the region's name, already spaced
     * @param style the style to draw it in
     */
    static void sectionTitle(Frame frame, Rect rect, String title, Style style) {
        if (rect.width() <= 0 || rect.height() <= 0) {
            return;
        }
        frame.renderWidget(bar(ShellColumns.clipTo(title.stripTrailing(), rect.width()), style),
                           rect);
    }

    /**
     * A scrollable body of styled lines inside a block.
     *
     * @param lines  what to draw, one per row before wrapping
     * @param block  the chrome around it
     * @param style  the default style
     * @param scroll how many rows are hidden above the top
     * @return the widget
     */
    static Paragraph paragraph(List<Line> lines, Block block, Style style, int scroll) {
        return Paragraph.builder()
                .text(Text.from(lines))
                .block(block)
                .style(style)
                .overflow(Overflow.CLIP)
                .scroll(scroll)
                .build();
    }

    /**
     * A single-line, full-width styled bar. The padding spaces carry the bar's background.
     *
     * @param content what the bar says, already fitted to its width
     * @param style   the bar's style
     * @return the widget
     */
    static Paragraph bar(String content, Style style) {
        return Paragraph.builder()
                .text(Text.from(Line.styled(content, style)))
                .style(style)
                .overflow(Overflow.CLIP)
                .build();
    }

    /**
     * Wraps each source line to {@code width} and applies its semantic style to every fragment.
     *
     * @param out    where the styled lines are appended
     * @param source the raw lines
     * @param theme  what decides a line's style
     * @param width  the columns available
     */
    static void styledLines(List<Line> out, List<String> source, TuiTheme theme, int width) {
        for (String src : source) {
            Style style = OutputLineStyler.styleFor(src, theme);
            for (String fragment : ShellColumns.wrapOne(src, width)) {
                out.add(Line.styled(fragment, style));
            }
        }
    }

    /** A style that can be handed to a widget, for a theme lookup that may not have one. */
    static Style nonNull(Style style) {
        return style == null ? Style.EMPTY : style;
    }
}
