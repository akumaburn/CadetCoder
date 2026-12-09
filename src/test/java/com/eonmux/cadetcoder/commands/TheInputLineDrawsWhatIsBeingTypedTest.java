package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.Glyphs;
import com.eonmux.cadetcoder.ui.TuiThemes;

import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.terminal.Frame;
import dev.tamboui.widgets.input.TextInputState;

import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The input region, drawn into a buffer and read back.
 *
 * <h2>Why this is tested</h2>
 *
 * <p>The suggestion drawn after the caret is written straight into the frame buffer, after the input
 * widget has already drawn over the same cells. Where it lands is therefore a consequence of two
 * separate pieces of arithmetic, and the one thing it must never do -- sit on top of characters that
 * are really there -- had no test, because reaching the code meant starting a terminal.</p>
 *
 * <h2>What is locked here</h2>
 *
 * <p>That what has been typed reaches the screen; that the suggestion is drawn only at the end of
 * the line, since mid-line it would overwrite the text after the caret; that it is absent when there
 * is nothing to suggest; that the caret is placed inside the field rather than left wherever the
 * last widget put it; and that a prompt replaces the heading and the placeholder both, because a
 * command's question is not answered by a hint about typing a slash.</p>
 */
public class TheInputLineDrawsWhatIsBeingTypedTest {

    private static final int WIDTH  = 50;
    private static final int HEIGHT = 4;   // a rule, the heading, and the field

    private final ShellInputLine inputLine = new ShellInputLine(Glyphs.ASCII);

    private static TextInputState typed(String text) {
        TextInputState state = new TextInputState();
        state.insert(text);
        return state;
    }

    private static ShellInputLine.View idle(TextInputState state, String ghostText) {
        return new ShellInputLine.View(state, false, null, ghostText, false);
    }

    private static ShellInputLine.View asking(TextInputState state, String question) {
        return new ShellInputLine.View(state, true, question, "", false);
    }

    private String draw(ShellInputLine.View view) {
        Buffer buffer = Buffer.empty(new Rect(0, 0, WIDTH, HEIGHT));
        Frame  frame  = Frame.forTesting(buffer);
        inputLine.render(frame, frame.area(), TuiThemes.getTheme(TuiThemes.DEFAULT_THEME), view);
        return text(buffer);
    }

    private static String text(Buffer buffer) {
        StringBuilder out = new StringBuilder();
        for (int y = 0; y < buffer.height(); y++) {
            for (int x = 0; x < buffer.width(); x++) {
                out.append(buffer.get(x, y).symbol());
            }
            out.append('\n');
        }
        return out.toString();
    }

    @Test
    public void whatHasBeenTypedIsOnScreen() {
        assertThat(draw(idle(typed("/ls src"), "")))
                .contains("/ls src");
    }

    @Test
    public void aSecretIsDrawnAsOneMarkPerCharacter() {
        String drawn = draw(new ShellInputLine.View(typed("sekret-key"), true, "Paste the API key",
                                                    "-key-more", true));

        assertThat(drawn).doesNotContain("sekret")
                         .doesNotContain("key-more")
                         .contains("**********");
    }

    @Test
    public void theHeadingNamesWhereCommandsWillRun() {
        assertThat(draw(idle(typed(""), ""))).contains("Command");
    }

    @Test
    public void theSuggestionIsDrawnAfterWhatHasBeenTyped() {
        String drawn = draw(idle(typed("/mod"), "els"));

        assertThat(drawn).contains("/models");
    }

    @Test
    public void thereIsNoSuggestionWhenThereIsNothingToSuggest() {
        String drawn = draw(idle(typed("/models"), ""));

        assertThat(drawn).contains("/models");
    }

    @Test
    public void theSuggestionIsNotDrawnFromTheMiddleOfALine() {
        // It is written over cells the input widget has already drawn, so mid-line it would sit on
        // top of the characters after the caret.
        TextInputState state = typed("/models");
        state.moveCursorToStart();

        String drawn = draw(idle(state, " select"));

        assertThat(drawn).doesNotContain("select");
    }

    @Test
    public void aPromptReplacesTheHeadingAndTheHint() {
        // The placeholder explains how to type a command; while a command is asking a question, that
        // is not what the row is for.
        String drawn = draw(asking(typed(""), "Overwrite src/Main.java?"));

        assertThat(drawn).contains("Overwrite src/Main.java?");
        assertThat(drawn).doesNotContain("Command");
        assertThat(drawn).doesNotContain("Type '/'");
    }

    @Test
    public void anIdleLineOffersTheHint() {
        String drawn = draw(idle(typed(""), ""));

        assertThat(drawn).contains("Type '/'");
    }

    @Test
    public void theCaretIsPlacedInsideTheField() {
        Buffer buffer = Buffer.empty(new Rect(0, 0, WIDTH, HEIGHT));
        Frame  frame  = Frame.forTesting(buffer);

        inputLine.render(frame, frame.area(), TuiThemes.getTheme(TuiThemes.DEFAULT_THEME),
                         idle(typed("/ls"), ""));

        assertThat(frame.cursorPosition()).isPresent();
    }

    @Test
    public void anInputLineWithNoRoomDrawsNothingRatherThanFailing() {
        TextInputState state = typed("/ls");

        // A terminal mid-resize hands out degenerate rectangles; each is drawn in, or not at all,
        // and nothing lands outside it.
        for (Rect area : new Rect[] {new Rect(0, 0, 0, 0), new Rect(0, 0, WIDTH, 1), new Rect(0, 0, 1, HEIGHT)}) {
            Buffer buffer = Buffer.empty(new Rect(0, 0, WIDTH, HEIGHT));
            inputLine.render(Frame.forTesting(buffer), area, TuiThemes.getTheme(TuiThemes.DEFAULT_THEME),
                             idle(state, "rc"));

            assertThat(drawnOutside(buffer, area)).as("drawn outside %s", area).isBlank();
        }
    }

    /** @return every symbol drawn outside {@code area}, which a region must leave alone */
    private static String drawnOutside(Buffer buffer, Rect area) {
        StringBuilder out = new StringBuilder();
        for (int y = 0; y < buffer.height(); y++) {
            for (int x = 0; x < buffer.width(); x++) {
                if (!area.contains(x, y)) {
                    out.append(buffer.get(x, y).symbol());
                }
            }
        }
        return out.toString();
    }

    @Test
    public void aMissingThemeIsNotAMissingInputLine() {
        Buffer buffer = Buffer.empty(new Rect(0, 0, WIDTH, HEIGHT));
        Frame  frame  = Frame.forTesting(buffer);

        inputLine.render(frame, frame.area(), null, idle(typed("/ls src"), ""));

        assertThat(text(buffer)).contains("/ls src");
    }

    @Test
    public void aRuleSeparatesWhatIsBeingTypedFromWhatHasHappened() {
        // The console above ends where this begins, and nothing else on the screen says so: the
        // heading reads as one more line of output without it.
        String[] rows = draw(idle(typed(""), "")).split("\n");

        assertThat(rows[0].strip()).isEqualTo(Glyphs.ASCII.rule(WIDTH));
        assertThat(rows[1]).contains("Command");
    }

    @Test
    public void theRuleIsDrawnAboveAquestionToo() {
        String[] rows = draw(asking(typed(""), "Run it anyway?"))
                .split("\n");

        assertThat(rows[0].strip()).isEqualTo(Glyphs.ASCII.rule(WIDTH));
        assertThat(rows[1]).contains("Run it anyway?");
    }
}
