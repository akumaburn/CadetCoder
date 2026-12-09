package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.request.PromptImage;

import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.widgets.input.TextInputState;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The line being typed: editing it, recalling earlier lines into it, completing a command name in
 * it, and what the paste markers in it stand for.
 *
 * <p>One object because these all act on the same text and the same caret. Recall replaces the
 * line, a paste inserts a marker at the caret, Right at the end of the line accepts the predicted
 * command name -- and each of them has to leave the others' view of the line correct.</p>
 *
 * <p>Runs on the render thread, which is the only thread that handles keys and pastes.</p>
 */
final class ShellLineEditor {

    /** How many of the most recent lines the history listing shows. */
    private static final int LISTED = 20;

    private final TextInputState        state = new TextInputState();
    private final ShellPastes           pastes = new ShellPastes();
    private final CommandHistory        history;
    private final Supplier<Set<String>> commandNames;
    private final PromptHandshake       prompt;
    private final ShellRepaint          repaint;

    /** Where in the history Up and Down are; {@code history.size()} means "the line being typed". */
    private int historyIndex;

    /**
     * @param history      the lines typed before, this session and earlier ones
     * @param commandNames the command names a typed name can be completed to
     * @param prompt       a running command's question, while one is waiting for the answer
     * @param repaint      asked for a redraw when the line is replaced
     */
    ShellLineEditor(CommandHistory history, Supplier<Set<String>> commandNames,
                    PromptHandshake prompt, ShellRepaint repaint) {
        this.history      = history;
        this.commandNames = commandNames;
        this.prompt       = prompt;
        this.repaint      = repaint;
        this.historyIndex = history.size();
    }

    /** @return the line as typed, paste markers and all */
    String text() {
        return state.text();
    }

    /**
     * What the input line is drawn from this frame.
     *
     * @return the line, the question it answers if any, and the predicted rest of a command name
     */
    ShellInputLine.View view() {
        return new ShellInputLine.View(state, prompt.isActive(), prompt.text(),
                                       completion().ghostText(), prompt.isSecret());
    }

    /**
     * Applies a key that is not one of the shell's own.
     *
     * <p>Ctrl and Alt both make a move word-wise, because terminals disagree about which one
     * carries a word-wise key: xterm and most Linux terminals send Ctrl+Left, and the macOS ones send
     * Alt+Left.</p>
     *
     * @param k the key
     * @return whether it changed the line or the caret
     */
    boolean edit(KeyEvent k) {
        switch (k.code()) {
            case BACKSPACE:
                return backspace(k);
            case DELETE:
                state.deleteForward();
                return true;
            case LEFT:
                return left(k);
            case RIGHT:
                return right(k);
            case HOME:
                state.moveCursorToStart();
                return true;
            case END:
                state.moveCursorToEnd();
                return true;
            case CHAR:
                return character(k);
            default:
                return false;
        }
    }

    private static boolean byWord(KeyEvent k) {
        return k.modifiers().ctrl() || k.modifiers().alt();
    }

    private boolean backspace(KeyEvent k) {
        if (byWord(k)) {
            deleteWordBefore();
        } else {
            state.deleteBackward();
        }
        return true;
    }

    private boolean left(KeyEvent k) {
        if (byWord(k)) {
            moveCaretTo(InputEditing.previousWord(state.text(), state.cursorPosition()));
        } else {
            state.moveCursorLeft();
        }
        return true;
    }

    /**
     * Right: a character or a word on; at the end of the line, where there is no movement left to
     * make, it accepts the predicted command name -- the convention shells with inline suggestions
     * use. Tab is not available for this: it moves between panes.
     */
    private boolean right(KeyEvent k) {
        if (byWord(k)) {
            moveCaretTo(InputEditing.nextWord(state.text(), state.cursorPosition()));
            return true;
        }
        if (state.cursorPosition() >= state.length() && acceptCompletion()) {
            return true;
        }
        state.moveCursorRight();
        return true;
    }

    /** A printable character is typed; a chord on a letter may be a word-wise edit. */
    private boolean character(KeyEvent k) {
        if (byWord(k)) {
            return chord(k);
        }
        int cp = k.codePoint();
        if (cp >= 32 && cp != 127) {
            state.insert(k.string());
            return true;
        }
        return false;
    }

    /**
     * Ctrl+W deletes the word behind the caret, as it does in every shell. Alt+B and Alt+F are the
     * other spelling of a word-wise move, for a terminal that sends those rather than a modified
     * arrow.
     */
    private boolean chord(KeyEvent k) {
        int letter = Character.toLowerCase(k.codePoint());
        if (k.modifiers().ctrl() && letter == 'w') {
            deleteWordBefore();
            return true;
        }
        if (k.modifiers().alt() && letter == 'b') {
            moveCaretTo(InputEditing.previousWord(state.text(), state.cursorPosition()));
            return true;
        }
        if (k.modifiers().alt() && letter == 'f') {
            moveCaretTo(InputEditing.nextWord(state.text(), state.cursorPosition()));
            return true;
        }
        return false;
    }

    /**
     * Walks the caret to an index.
     *
     * <p>One step at a time because that is what the field offers: it exposes where the caret is
     * and how to move it by one, and moving it by one is how it keeps its own view of the line
     * scrolled to where the caret now is.</p>
     *
     * @param target where the caret should end up
     */
    private void moveCaretTo(int target) {
        int at = state.cursorPosition();
        while (at > target) {
            state.moveCursorLeft();
            at--;
        }
        while (at < target) {
            state.moveCursorRight();
            at++;
        }
    }

    /** Deletes from the caret back to the start of the word behind it. */
    private void deleteWordBefore() {
        int caret = state.cursorPosition();
        int from  = InputEditing.previousWord(state.text(), caret);
        for (int i = caret; i > from; i--) {
            state.deleteBackward();
        }
    }

    /**
     * The prediction for what is currently typed.
     *
     * <p>Recomputed rather than cached: it is a prefix scan over a few dozen names, run once per
     * frame, and a cache would have to be invalidated on every keystroke, paste, history navigation
     * and clear.</p>
     */
    private CommandCompletion completion() {
        if (prompt.isActive()) {
            return CommandCompletion.NONE;
        }
        return CommandCompletion.of(state.text(), commandNames.get());
    }

    /**
     * Appends the predicted remainder of the command name.
     *
     * @return {@code true} when something was appended
     */
    private boolean acceptCompletion() {
        CommandCompletion completion = completion();
        if (!completion.hasSuffix()) {
            return false;
        }
        state.insert(completion.getSuffix());
        return true;
    }

    /**
     * Inserts a paste at the caret, as a marker when it is too big to read at the prompt.
     *
     * @param pasted what the terminal delivered
     */
    void paste(String pasted) {
        if (pasted == null || pasted.isEmpty()) {
            return;
        }
        state.insert(pastes.insertionFor(pasted));
        repaint.request();
    }

    /**
     * @param line a line as typed
     * @return the line with each paste marker put back to what it stands for, which is what runs
     */
    String expand(String line) {
        return pastes.expand(line);
    }

    /**
     * @param line a line as typed
     * @return the pictures whose markers are still in it, in the order they were dropped
     */
    List<PromptImage> picturesIn(String line) {
        return pastes.picturesIn(line);
    }

    /**
     * Throws away the line being typed.
     *
     * <p>Recall starts from the newest command again. What Up means depends on where in the history
     * the line came from, and after this the line came from nowhere -- leaving the index where it
     * was made the next Up step back from a command that is no longer on screen.</p>
     *
     * @return whether there was anything to clear
     */
    boolean clear() {
        if (state.text().isEmpty()) {
            return false;
        }
        state.clear();
        historyIndex = history.size();
        repaint.request();
        return true;
    }

    /** Empties the field after its line has been taken, leaving history recall where it is. */
    void discard() {
        state.clear();
    }

    /**
     * Keeps a line in the history, and starts recall from it.
     *
     * @param recorded the line as it is kept, secrets masked
     */
    void remember(String recorded) {
        history.add(recorded);
        historyIndex = history.size();
    }

    /**
     * Up / Down: walks back through what has been typed.
     *
     * @param direction -1 for older, 1 for newer
     */
    void recall(int direction) {
        if (history.isEmpty()) {
            return;
        }
        historyIndex += direction;
        if (historyIndex < 0) {
            historyIndex = 0;
        } else if (historyIndex >= history.size()) {
            historyIndex = history.size();
            state.setText("");
            repaint.request();
            return;
        }
        state.setText(history.get(historyIndex));
        repaint.request();
    }

    /** @return the most recent lines, numbered as the history counts them, oldest first */
    List<String> recentHistory() {
        List<String> listed = new ArrayList<>();
        for (int i = Math.max(0, history.size() - LISTED); i < history.size(); i++) {
            listed.add((i + 1) + ": " + history.get(i));
        }
        return listed;
    }
}
