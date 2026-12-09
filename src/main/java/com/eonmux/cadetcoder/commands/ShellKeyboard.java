package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.PermissionMode;
import com.eonmux.cadetcoder.logging.SessionLogger;
import com.eonmux.cadetcoder.ui.Glyphs;

import dev.tamboui.tui.event.KeyEvent;

import java.util.EnumMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * What a key press or a paste does: one of the shell's own keys, or an edit of the line being
 * typed.
 *
 * <p>What a key MEANS is {@link ShellKeys}'s to decide, where it can be asked without a terminal;
 * this carries it out. The help overlay is modal, so while it is up every key is the overlay's and a
 * paste goes nowhere.</p>
 *
 * <p>Runs on the render thread, which is the only thread that handles keys. The one flag it keeps is
 * {@code volatile} because a frame reads it.</p>
 */
final class ShellKeyboard {

    /**
     * The parts of the shell a key reads and changes.
     *
     * @param help       the help overlay, modal while it is up
     * @param console    the console's focus and page size
     * @param editor     the line being typed
     * @param selection  the text selected in the transcript
     * @param navigation moving about the console
     * @param submission what Enter does with a typed line
     * @param activity   whether a command is running
     * @param scrollback where the shell's own lines are written
     * @param prompt     a running command's question, while one is waiting for the answer
     * @param flash      the transient notice in the console's corner
     * @param repaint    asked for a redraw when something changed
     * @param glyphs     the marks this terminal can draw
     */
    record Wiring(ShellHelp help, ShellConsoleView console, ShellLineEditor editor,
                  ShellSelection selection, ShellNavigation navigation,
                  ShellSubmission submission, ShellActivity activity, ShellScrollback scrollback,
                  PromptHandshake prompt, ShellFlash flash, ShellRepaint repaint, Glyphs glyphs) {
    }

    /**
     * What a key asks of the shell as a whole.
     *
     * @param interrupt stops the running command
     * @param quit      ends the session
     * @param clear     clears the console
     * @param nextMode  moves to the next permission mode, and says which one it is
     */
    record Requests(Runnable interrupt, Runnable quit, Runnable clear,
                    Supplier<PermissionMode> nextMode) {
    }

    private final Wiring                          parts;
    private final Map<ShellKeys.Action, Runnable> actions;

    /** Set between a Ctrl+C that asked whether to quit and the press that answers it. */
    private volatile boolean quitAsked;

    /**
     * @param parts    what a key reads and changes
     * @param requests what a key asks of the shell as a whole
     */
    ShellKeyboard(Wiring parts, Requests requests) {
        this.parts   = parts;
        this.actions = actions(requests);
    }

    /**
     * Carries out one key press.
     *
     * @param k the key
     * @return whether the screen needs drawing again
     */
    boolean onKey(KeyEvent k) {
        if (parts.help().isVisible()) {
            parts.help().onKey(k, parts.console().page());
            parts.repaint().request();
            return true;
        }
        ShellKeys.Action action = ShellKeys.classify(k, keyState());
        if (ShellKeys.endsTheQuestion(k)) {
            quitAsked = false;
        }
        if (action == ShellKeys.Action.NONE) {
            return parts.editor().edit(k);
        }
        actions.getOrDefault(action, () -> { }).run();
        return true;
    }

    /**
     * Inserts what the terminal delivered as one paste.
     *
     * @param text the pasted text
     * @return whether it went in, which it does not while the help overlay hides the input line
     */
    boolean onPaste(String text) {
        if (parts.help().isVisible()) {
            return false;
        }
        parts.editor().paste(text);
        return true;
    }

    /** The part of the shell's state a keystroke's meaning depends on. */
    private ShellKeys.State keyState() {
        return new ShellKeys.State(parts.activity().isProcessing(), parts.prompt().isActive(),
                                   parts.selection().hasText(), quitAsked);
    }

    /** What each of the shell's own keys does; a key not listed is the input line's. */
    private Map<ShellKeys.Action, Runnable> actions(Requests requests) {
        Map<ShellKeys.Action, Runnable> map = new EnumMap<>(ShellKeys.Action.class);
        map.put(ShellKeys.Action.IGNORE, () -> { });
        map.put(ShellKeys.Action.OPEN_HELP, this::openHelp);
        map.put(ShellKeys.Action.DISMISS, this::dismiss);
        map.put(ShellKeys.Action.INTERRUPT, requests.interrupt());
        map.put(ShellKeys.Action.SHOW_HISTORY,
                () -> parts.scrollback().history(parts.editor().recentHistory()));
        map.put(ShellKeys.Action.TOGGLE_SELECT_MODE, parts.selection()::toggleSelectMode);
        map.put(ShellKeys.Action.OPEN_OVERVIEW, parts.navigation()::openOverview);
        map.put(ShellKeys.Action.COPY_SELECTION, parts.selection()::copy);
        map.put(ShellKeys.Action.COPY_SELECTION_THEN_CLEAR, parts.selection()::copyThenClear);
        map.put(ShellKeys.Action.CONFIRM_QUIT, this::askWhetherToQuit);
        map.put(ShellKeys.Action.QUIT, requests.quit());
        map.put(ShellKeys.Action.CLEAR_OUTPUT, requests.clear());
        map.put(ShellKeys.Action.CLEAR_INPUT, parts.editor()::clear);
        map.put(ShellKeys.Action.CYCLE_PERMISSION_MODE,
                () -> cyclePermissionMode(requests.nextMode()));
        map.putAll(movementKeys());
        return map;
    }

    /** The keys that move around the console, or send what has been typed. */
    private Map<ShellKeys.Action, Runnable> movementKeys() {
        Map<ShellKeys.Action, Runnable> map = new EnumMap<>(ShellKeys.Action.class);
        map.put(ShellKeys.Action.FOCUS_NEXT, parts.navigation()::focusNext);
        map.put(ShellKeys.Action.PAGE_UP, parts.navigation()::pageUp);
        map.put(ShellKeys.Action.PAGE_DOWN, parts.navigation()::pageDown);
        map.put(ShellKeys.Action.GO_TOP, parts.navigation()::goTop);
        map.put(ShellKeys.Action.GO_TAIL, parts.navigation()::goTail);
        map.put(ShellKeys.Action.LINE_UP, () -> upOrDown(-1));
        map.put(ShellKeys.Action.LINE_DOWN, () -> upOrDown(1));
        map.put(ShellKeys.Action.SUBMIT, this::onEnter);
        return map;
    }

    private void openHelp() {
        parts.help().open();
        parts.repaint().request();
    }

    /**
     * Confirms that Ctrl+C is meant to end the session, and remembers that it asked.
     *
     * <p>Said in the transcript rather than as a status line, so it survives whatever is redrawn
     * next and is still on screen when the second press arrives.</p>
     */
    private void askWhetherToQuit() {
        quitAsked = true;
        parts.scrollback().line(parts.glyphs().warningMarker()
                                + " Press Ctrl+C again to exit, or Ctrl+Q. Anything else carries on.");
    }

    /**
     * Escape: backs out of whatever is innermost.
     *
     * <p>Which one that is, is decided by {@link ShellKeys.EscapeContext#dismissal}, where the order
     * can be asked about without a terminal. Ctrl+U clears the line whatever else is going on; here
     * it is what Escape means once there is no mode left to leave.</p>
     */
    private void dismiss() {
        ShellKeys.EscapeContext context = new ShellKeys.EscapeContext(
                parts.prompt().isActive(), parts.selection().isSelectMode(),
                parts.selection().isActive(), parts.console().isFocused(),
                !parts.editor().text().isEmpty());
        switch (context.dismissal()) {
            case PROMPT -> {
                parts.prompt().cancel();
                parts.editor().discard();
                parts.repaint().request();
            }
            case SELECT_MODE -> parts.selection().setSelectMode(false);
            case SELECTION -> parts.selection().clear();
            case FOCUS -> parts.navigation().exitFocus();
            case INPUT -> parts.editor().clear();
            case NOTHING -> { }
        }
    }

    /**
     * Up / Down: picks a line of the overview or scrolls the focused result when the console has a
     * use for the key, and otherwise walks back through what has been typed.
     *
     * <p>The two never both apply: command history is recalled into the input line, and the input
     * line is not what Up is for while a result is filling the console.</p>
     *
     * @param direction -1 for up, 1 for down
     */
    private void upOrDown(int direction) {
        if (!parts.navigation().lineBy(direction) && !parts.prompt().isActive()) {
            parts.editor().recall(direction);
        }
    }

    /**
     * Moves to the next permission mode, and says which one it is.
     *
     * <p>The status bar shows the mode as well. The notice says what it means, because the person
     * who pressed the key is reading the screen at that moment.</p>
     */
    private void cyclePermissionMode(Supplier<PermissionMode> nextMode) {
        PermissionMode mode = nextMode.get();
        SessionLogger.getInstance().logSessionEvent("PERMISSION_MODE",
                                                    "Permission mode is now " + mode.label());
        parts.flash().show("Permissions: " + PermissionsCommand.describe(mode));
    }

    /**
     * Enter: answers a waiting question, sends the line, or opens the picked line of the overview.
     *
     * <p>The overview is opened only with an empty line, so Enter never opens a pane instead of
     * running what was typed. A command is still submitted while the overview is up.</p>
     */
    private void onEnter() {
        ShellLineEditor editor = parts.editor();
        if (parts.prompt().isActive()) {
            String answer = editor.text();
            editor.discard();
            parts.prompt().submit(editor.expand(answer));
            return;
        }
        String typed = editor.text().trim();
        if (!typed.isEmpty()) {
            parts.submission().submit(typed);
        } else if (parts.navigation().showingOverview()) {
            parts.navigation().openSelectedPane();
        }
    }
}
