package com.eonmux.cadetcoder.commands;

import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.KeyModifiers;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The input line: typing and word-wise editing, completing a command name with Right at the end
 * of the line, standing a big paste in for itself, and walking back through what was typed before.
 */
public class TheLineBeingTypedIsEditedAndRecalledTest {

    private static final KeyModifiers CTRL = KeyModifiers.of(true, false, false);
    private static final KeyModifiers ALT  = KeyModifiers.of(false, true, false);

    @TempDir
    Path dir;

    private ShellRepaint    repaint;
    private ShellLineEditor editor;

    @BeforeEach
    public void openAnEmptyLine() {
        repaint = new ShellRepaint();
        editor  = new ShellLineEditor(new CommandHistory(dir.resolve("history.log")),
                                      () -> Set.of("status", "session"), new PromptHandshake(),
                                      repaint);
    }

    private void type(String text) {
        text.chars().forEach(c -> editor.edit(KeyEvent.ofChar((char) c)));
    }

    @Test
    public void printableKeysAreTyped() {
        type("hello");

        assertThat(editor.text()).isEqualTo("hello");
    }

    @Test
    public void backspaceDeletesACharacterAndCtrlBackspaceAWord() {
        type("say hello");

        editor.edit(KeyEvent.ofKey(KeyCode.BACKSPACE));

        assertThat(editor.text()).isEqualTo("say hell");

        editor.edit(KeyEvent.ofKey(KeyCode.BACKSPACE, CTRL));

        assertThat(editor.text()).isEqualTo("say ");
    }

    @Test
    public void ctrlWDeletesTheWordBehindTheCaret() {
        type("say hello");

        assertThat(editor.edit(KeyEvent.ofChar('w', CTRL))).isTrue();

        assertThat(editor.text()).isEqualTo("say ");
    }

    @Test
    public void altBMovesBackAWordSoTypingLandsThere() {
        type("say hello");

        editor.edit(KeyEvent.ofChar('b', ALT));
        type("x");

        assertThat(editor.text()).isEqualTo("say xhello");
    }

    @Test
    public void homeAndEndMoveToEachEndOfTheLine() {
        type("bc");

        editor.edit(KeyEvent.ofKey(KeyCode.HOME));
        type("a");
        editor.edit(KeyEvent.ofKey(KeyCode.END));
        type("d");

        assertThat(editor.text()).isEqualTo("abcd");
    }

    @Test
    public void rightAtTheEndOfTheLineAcceptsThePredictedCommand() {
        type("/sta");

        editor.edit(KeyEvent.ofKey(KeyCode.RIGHT));

        assertThat(editor.text()).isEqualTo("/status");
    }

    @Test
    public void theInputLineShowsWhatIsPredicted() {
        type("/sta");

        assertThat(editor.view().ghostText()).isEqualTo("tus");
        assertThat(editor.view().prompting()).isFalse();
    }

    @Test
    public void aKeyThatIsNotAnEditIsLeftAlone() {
        assertThat(editor.edit(KeyEvent.ofKey(KeyCode.F12))).isFalse();
        assertThat(editor.text()).isEmpty();
    }

    @Test
    public void aBigPasteStandsInForItselfAndIsPutBackWhenRun() {
        String big = "x".repeat(PastedText.MAX_INLINE_CHARS + 1);

        editor.paste(big);

        assertThat(editor.text()).isNotEqualTo(big);
        assertThat(editor.expand(editor.text())).isEqualTo(big);
        assertThat(repaint.take()).isTrue();
    }

    @Test
    public void anEmptyPasteChangesNothing() {
        editor.paste("");

        assertThat(editor.text()).isEmpty();
        assertThat(repaint.take()).isFalse();
    }

    @Test
    public void upRecallsTheNewestLineAndDownComesBackToAnEmptyOne() {
        editor.remember("first");
        editor.remember("second");

        editor.recall(-1);

        assertThat(editor.text()).isEqualTo("second");

        editor.recall(-1);
        editor.recall(-1);

        assertThat(editor.text()).isEqualTo("first");

        editor.recall(1);
        editor.recall(1);

        assertThat(editor.text()).isEmpty();
    }

    @Test
    public void recallWithNoHistoryChangesNothing() {
        type("draft");

        editor.recall(-1);

        assertThat(editor.text()).isEqualTo("draft");
    }

    @Test
    public void clearingTheLineStartsRecallFromTheNewestAgain() {
        editor.remember("first");
        editor.remember("second");
        editor.recall(-1);
        editor.recall(-1);

        assertThat(editor.clear()).isTrue();
        editor.recall(-1);

        assertThat(editor.text()).isEqualTo("second");
    }

    @Test
    public void clearingAnEmptyLineSaysThereWasNothing() {
        assertThat(editor.clear()).isFalse();
    }

    @Test
    public void theHistoryListingIsNumberedOldestFirst() {
        editor.remember("first");
        editor.remember("second");

        assertThat(editor.recentHistory()).containsExactly("1: first", "2: second");
    }
}
