package com.eonmux.cadetcoder.commands;

import dev.tamboui.tui.event.Event;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.MouseEvent;
import dev.tamboui.tui.event.PasteEvent;
import dev.tamboui.tui.event.ResizeEvent;
import dev.tamboui.tui.event.TickEvent;

/**
 * Where each event the terminal delivers goes, and whether the screen has to be drawn again after
 * it.
 *
 * <p>Keys and pastes go to {@link ShellKeyboard} and the mouse to {@link ShellMouse}, except while
 * the help overlay is up: it is modal, for the wheel as much as for keys. A tick moves whatever moves
 * on its own, and starts the next queued line once the shell is free.</p>
 *
 * <p>Runs on the render thread, which delivers every event.</p>
 */
final class ShellEvents {

    /**
     * Where events go, and what a tick moves.
     *
     * @param keyboard   what keys and pastes do
     * @param mouse      what the mouse does to the console
     * @param help       the help overlay, modal while it is up
     * @param activity   the running command, whose spinner turns on each tick
     * @param flash      the transient notice, which counts down on each tick
     * @param selection  a drag held at the console's edge, which keeps scrolling on each tick
     * @param console    the console's focus, for a pane watching live work
     * @param submission the queue, whose next line starts once the shell is free
     * @param repaint    a redraw asked for since the last frame
     */
    record Wiring(ShellKeyboard keyboard, ShellMouse mouse, ShellHelp help, ShellActivity activity,
                  ShellFlash flash, ShellSelection selection, ShellConsoleView console,
                  ShellSubmission submission, ShellRepaint repaint) {
    }

    private final Wiring parts;

    /**
     * @param parts where events go, and what a tick moves
     */
    ShellEvents(Wiring parts) {
        this.parts = parts;
    }

    /**
     * Handles one event.
     *
     * @param event what the terminal delivered
     * @return whether the screen needs drawing again
     */
    boolean handle(Event event) {
        if (event instanceof TickEvent) {
            return onTick();
        }
        if (event instanceof ResizeEvent) {
            return true; // re-render against the new terminal dimensions
        }
        if (event instanceof MouseEvent) {
            return onMouse((MouseEvent) event);
        }
        if (event instanceof PasteEvent) {
            return parts.keyboard().onPaste(((PasteEvent) event).text());
        }
        if (event instanceof KeyEvent) {
            return parts.keyboard().onKey((KeyEvent) event);
        }
        return false;
    }

    /**
     * One render tick: whatever moves on its own moves, and the next queued line starts when the
     * shell is free.
     *
     * <p>A worker's transcript and a job's output both grow without asking for a redraw: nothing in
     * this process writes them, and a job is a separate process entirely. So a pane watching live
     * work froze on screen the moment the shell went idle. A focused pane is redrawn on the tick
     * instead, which also turns the spinner in its heading.</p>
     *
     * @return whether anything changed that needs drawing
     */
    private boolean onTick() {
        // The spinner, and the output streamed since the last frame.
        boolean redraw = parts.activity().tick();
        redraw |= parts.flash().tick();
        redraw |= parts.selection().dragHeldAtEdge();
        redraw |= parts.console().isFocused() && parts.console().focusedPane() != null;
        redraw |= parts.submission().startTheNextQueuedLine();
        redraw |= parts.repaint().take();
        return redraw;
    }

    /**
     * The overlay is modal for the mouse too. It was modal only for keys, so a wheel scroll moved
     * the transcript hidden behind it and a drag started a selection against the hit map of a view
     * nobody could see -- releasing it copied text chosen at random.
     */
    private boolean onMouse(MouseEvent m) {
        if (!parts.help().isVisible()) {
            return parts.mouse().onMouse(m);
        }
        boolean scrolled = parts.help().onMouse(m, ShellPointer.WHEEL_LINES);
        if (scrolled) {
            parts.repaint().request();
        }
        return scrolled;
    }
}
