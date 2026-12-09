package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.Glyphs;
import com.eonmux.cadetcoder.ui.TuiTheme;

import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Position;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.Style;
import dev.tamboui.terminal.Frame;
import dev.tamboui.text.CharWidth;
import dev.tamboui.widgets.block.Block;
import dev.tamboui.widgets.block.Borders;
import dev.tamboui.widgets.input.TextInput;
import dev.tamboui.widgets.input.TextInputState;

import java.util.List;

/**
 * The bottom region: the line being typed, its heading, and the suggested rest of a command name.
 *
 * <h2>Why the heading changes rather than the field</h2>
 *
 * <p>The same row serves two different questions -- "what do you want to run" and whatever a running
 * command has stopped to ask -- and the field itself cannot say which, because it holds the answer
 * either way. So the heading carries it: the working directory while the shell is idle, and the
 * command's own question, in the accent colour, while one is waiting.</p>
 */
final class ShellInputLine {

    private final Glyphs glyphs;

    /**
     * @param glyphs the marks this terminal can draw
     */
    ShellInputLine(Glyphs glyphs) {
        this.glyphs = glyphs;
    }

    /**
     * What the input line is for this frame.
     *
     * @param typed      what has been typed and where the caret is
     * @param prompting  whether a command is waiting for an answer
     * @param promptText what it asked, when it is
     * @param ghostText  the predicted rest of the command name, empty when there is no prediction
     * @param secret     whether what is typed is drawn as one mark per character, for a key
     */
    record View(TextInputState typed, boolean prompting, String promptText, String ghostText,
                boolean secret) {

        /** @return this view as it is drawn: a secret's characters replaced by marks */
        View drawn() {
            return secret ? new View(masked(typed), prompting, promptText, ghostText, true) : this;
        }
    }

    /** The mark each character of a secret is drawn as. */
    private static final char SECRET_MARK = '*';

    /**
     * Draws the input region.
     *
     * <p>A rule, a heading row and a borderless field, matching the console: a boxed input put a
     * border character at both ends of the line being typed and two more full-width rules around
     * it. The rule above the heading is the one edge worth drawing -- it separates what you are
     * about to type from everything that has already happened, and it sits outside the transcript,
     * so nothing copied out of the console carries it.</p>
     *
     * @param frame the frame being built
     * @param rect  the region the input line occupies
     * @param theme the active theme
     * @param view  what has been typed, and what the line is for this frame
     */
    void render(Frame frame, Rect rect, TuiTheme theme, View view) {
        View  shown       = view.drawn();
        Style borderStyle = ShellWidgets.nonNull(
                theme == null ? null : view.prompting() ? theme.getAccent1() : theme.getFieldActive());

        List<Rect> region = ShellWidgets.dividedRegion(rect);
        ShellWidgets.sectionTitle(frame, region.get(0),
                                  glyphs.rule(region.get(0).width()), borderStyle);
        ShellWidgets.sectionTitle(frame, region.get(1),
                                  heading(view, rect.width(), region.get(1).width()), borderStyle);

        Rect  fieldRect  = region.get(2);
        Block inputBlock = Block.builder()
                .borders(Borders.NONE)
                .style(ShellWidgets.nonNull(theme == null ? null : theme.getWindowBackground()))
                .build();
        frame.renderStatefulWidget(field(inputBlock, theme, view), fieldRect, shown.typed());
        placeCaret(frame, inputBlock.inner(fieldRect), theme, shown);
    }

    /** The field the line is typed into, with the typing hint while nothing is being asked. */
    private TextInput field(Block block, TuiTheme theme, View view) {
        return TextInput.builder()
                .block(block)
                .style(ShellWidgets.nonNull(theme == null ? null : theme.getFieldActive()))
                .placeholder(view.prompting() ? "" : "Type '/' for a command " + glyphs.dash()
                                                     + " Right accepts the suggestion, F1 for help")
                .build();
    }

    /**
     * Places the terminal cursor inside the field, and draws the suggestion after it.
     *
     * @param frame the frame being built
     * @param inner the field's text area
     * @param theme the active theme
     * @param view  what is drawn in the field, a secret already masked
     */
    private static void placeCaret(Frame frame, Rect inner, TuiTheme theme, View view) {
        if (inner.isEmpty()) {
            return;
        }
        TextInputState state   = view.typed();
        int            cursorX = ShellColumns.cursorColumn(state.text(), state.cursorPosition(),
                                                           inner.left(), inner.width());
        if (!view.secret()) {
            String hint = visibleHint(state, view.ghostText(),
                                      inner.left() + inner.width() - cursorX);
            drawHint(frame, new Position(cursorX, inner.top()), hint, theme);
        }
        frame.setCursorPosition(cursorX, inner.top());
    }

    /**
     * The typed text as it is drawn for a secret: one mark per character, the caret where it is.
     *
     * @param typed what has been typed
     * @return a new state; {@code typed} is not changed
     */
    private static TextInputState masked(TextInputState typed) {
        TextInputState marks = new TextInputState(
                String.valueOf(SECRET_MARK).repeat(typed.length()));
        marks.moveCursorToStart();
        for (int i = 0; i < typed.cursorPosition(); i++) {
            marks.moveCursorRight();
        }
        return marks;
    }

    /** The heading for this frame: the command's question, or where commands will run. */
    private String heading(View view, int regionWidth, int columns) {
        if (view.prompting()) {
            return questionHeading(view.promptText(), glyphs, columns);
        }
        return commandHeading(ShellLabels.shortPath(System.getProperty("user.dir"),
                                                     System.getProperty("user.home"),
                                                     Math.max(0, regionWidth / 2)),
                              glyphs);
    }

    /**
     * The heading above the input line while a command waits for an answer.
     *
     * <p>The whole bar, less the " ? " before the question and the space after it. A question often
     * ends in what it wants typed, such as "(y/n)", so cutting it short to a title's budget cut off
     * the part that says how to answer.</p>
     *
     * @param promptText what the command asked
     * @param glyphs     the marks this terminal can draw
     * @param columns    the width of the bar the heading is drawn on
     * @return the heading, already spaced for the bar it is drawn on
     */
    static String questionHeading(String promptText, Glyphs glyphs, int columns) {
        return " ? " + ShellLabels.safeTitle(promptText, columns - 4, glyphs.ellipsis()) + " ";
    }

    /**
     * The heading above the input line while the shell waits for a command.
     *
     * @param where  the working directory, already shortened, or empty when there is none
     * @param glyphs the marks this terminal can draw
     * @return the heading, already spaced for the bar it is drawn on
     */
    static String commandHeading(String where, Glyphs glyphs) {
        if (where == null || where.isEmpty()) {
            return "  Command ";
        }
        return "  Command  " + glyphs.dash() + "  " + where + " ";
    }

    /**
     * The part of the predicted rest of the command name that fits after the caret.
     *
     * <p>Only ever shown at the end of the line: shown mid-line it would sit on top of the
     * characters after the cursor. Cut by display width, not by character count: cutting by index
     * can split a surrogate pair and leaves a wide character half-drawn over the text beside it.</p>
     *
     * @param state     what has been typed and where the caret is
     * @param ghostText the predicted rest of the command name, or {@code null}
     * @param available the columns between the caret and the end of the field
     * @return the text to draw, empty when there is nothing to show
     */
    static String visibleHint(TextInputState state, String ghostText, int available) {
        if (state.cursorPosition() < state.length() || available <= 0) {
            return "";
        }
        return CharWidth.substringByWidth(ShellColumns.nz(ghostText), available);
    }

    /**
     * Draws the suggestion after what has been typed.
     *
     * <p>Written into the frame buffer after the input widget has drawn, in the dim style, so it
     * reads as a suggestion rather than as text that is already there. {@code Right} at the end of
     * the line accepts it.</p>
     */
    private static void drawHint(Frame frame, Position at, String hint, TuiTheme theme) {
        Buffer buffer = frame.buffer();
        if (hint.isEmpty() || buffer == null) {
            return;
        }
        buffer.setString(at.x(), at.y(), hint,
                         ShellWidgets.nonNull(theme == null ? null : theme.getDim()));
    }
}
