package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.TextSelectionModel;

import dev.tamboui.tui.event.MouseEvent;

/**
 * Text selected in the live transcript: the drag that makes it, select mode, and copying it out.
 *
 * <h2>Why a drag freezes the view</h2>
 *
 * <p>The anchor is a document row worked out from a screen row. Streamed output that scrolled the
 * transcript mid-drag would put a different document row under that screen row, and the release
 * would copy text the user never covered. So a press holds the view where it is, and only dropping
 * the selection lets it go.</p>
 *
 * <p>Read by the render thread and changed by the key and mouse handlers, which run on the same
 * thread; the fields a frame reads are {@code volatile} so a frame never draws half a change.</p>
 */
final class ShellSelection {

    private final ShellConsoleView console;
    private final ShellClipboard   clipboard;
    private final ShellRepaint     repaint;

    private volatile TextSelectionModel selection = TextSelectionModel.EMPTY;

    /** Whether a left-button drag is in progress. */
    private volatile boolean selecting;

    /** Where the left button went down, so a release that never moved is treated as a click. */
    private int pressX = -1;
    private int pressY = -1;

    /** Where the pointer is now, so a drag held at an edge keeps scrolling on each tick. */
    private volatile int dragX = -1;
    private volatile int dragY = -1;

    /** Whether the mouse has been given over to selecting (F4), so a mis-click opens nothing. */
    private volatile boolean selectMode;

    /**
     * @param console   what the selection is made against, and what it holds still
     * @param clipboard where a selection is copied to
     * @param repaint   asked for a redraw whenever the highlight changes
     */
    ShellSelection(ShellConsoleView console, ShellClipboard clipboard, ShellRepaint repaint) {
        this.console   = console;
        this.clipboard = clipboard;
        this.repaint   = repaint;
    }

    /** @return the cells selected, for the frame to highlight */
    TextSelectionModel model() {
        return selection;
    }

    /** @return whether a selection is up, even one that covers nothing yet */
    boolean isActive() {
        return selection.isActive();
    }

    /** @return whether a selection covers at least one character */
    boolean hasText() {
        return selection.isActive() && !selection.isEmptySelection();
    }

    /** @return whether a drag is in progress */
    boolean isSelecting() {
        return selecting;
    }

    /** @return whether the mouse has been given over to selecting */
    boolean isSelectMode() {
        return selectMode;
    }

    /**
     * The part of the shell's state a mouse report's meaning depends on.
     *
     * @param prompt a running command's question, which a click must not take the focus from
     * @return the state to classify a report against
     */
    ShellPointer.State pointerState(PromptHandshake prompt) {
        return new ShellPointer.State(selectMode, prompt.isActive(), console.isFocused(), selecting,
                                      selection.isEmptySelection());
    }

    /**
     * Anchors a selection where the button went down.
     *
     * <p>Freezes the viewport for the duration of the drag so streamed output cannot auto-scroll the
     * transcript out from under the anchor, which would remap screen rows to different document rows
     * and copy the wrong text.</p>
     *
     * @param m the press
     */
    void begin(MouseEvent m) {
        pressX = m.x();
        pressY = m.y();
        dragX  = m.x();
        dragY  = m.y();
        int row = console.documentRowAt(m.y());
        if (row < 0) {
            return;
        }
        selection = selection.start(row, console.documentColumnAt(m.x()));
        selecting = true;
        console.freezeWhereItIs();
        repaint.request();
    }

    /**
     * Moves the far end of the selection to where the pointer now is, scrolling when it is held
     * past an edge.
     *
     * @param m the drag report
     */
    void extend(MouseEvent m) {
        dragX = m.x();
        dragY = m.y();
        console.scrollWhileHeld(console.dragScrollLines(dragY));
        followPointer();
    }

    /**
     * Ends a press that never moved: whatever result is under it is opened.
     *
     * @return whether a result was opened
     */
    boolean click() {
        selecting = false;
        clear();
        if (!console.focusSegmentAt(pressX, pressY)) {
            return false;
        }
        repaint.request();
        return true;
    }

    /**
     * Ends a drag by copying what it covered.
     *
     * <p>The selection stays highlighted after release so what was copied can be seen, and copied
     * again with Ctrl+Shift+C; Esc or a fresh press clears or replaces it.</p>
     */
    void release() {
        selecting = false;
        clipboard.copy(selection.extract(console.documentLines()));
        repaint.request();
    }

    /** Ends a drag with nothing selected and nothing opened. */
    void abandon() {
        selecting = false;
        clear();
    }

    /**
     * Scrolls a drag that is being held against the top or bottom edge, and brings the selection
     * with it.
     *
     * <p>Called on every render tick, because a pointer that has stopped moving stops producing
     * reports. Without it a drag would scroll only while the pointer kept jiggling, which is not
     * what holding against an edge means.</p>
     *
     * @return whether anything moved
     */
    boolean dragHeldAtEdge() {
        if (!selecting || !console.scrollWhileHeld(console.dragScrollLines(dragY))) {
            return false;
        }
        followPointer();
        return true;
    }

    /**
     * Puts the far end of the selection under the pointer.
     *
     * <p>Resolved against the nearest visible row rather than the exact one, so a drag that has left
     * the console -- over the input line, or above the heading -- still moves the selection. The
     * terminal keeps reporting a drag anywhere in its window while the button is down.</p>
     */
    void followPointer() {
        int row = console.documentRowNear(dragY);
        if (row < 0) {
            return;
        }
        selection = selection.extendTo(row, console.documentColumnAt(dragX));
        repaint.request();
    }

    /**
     * Drops any active or in-progress selection.
     *
     * <p>The freeze exists for the selection; with the selection gone, so is the reason to hold the
     * viewport still. The HOLD is released rather than the tail followed: a reader who was at the
     * bottom when they started selecting resumes following on the next draw, and one who had
     * deliberately scrolled back before selecting stays where they were.</p>
     */
    void clear() {
        selecting = false;
        console.releaseHold();
        if (selection.isActive()) {
            selection = TextSelectionModel.EMPTY;
            repaint.request();
        }
    }

    /** Forgets the selection along with the console it was made in, which has been emptied. */
    void forget() {
        selection = TextSelectionModel.EMPTY;
        selecting = false;
    }

    /**
     * Enters or leaves select mode.
     *
     * <p>The mode gives the mouse over to selecting. Dragging selects either way, so what changes is
     * that a click which never moved no longer opens the result under it: somebody who pressed F4 is
     * about to drag, and a mis-click that jumped into a result would throw that away.</p>
     *
     * <p>Entering clears any selection already on screen, so the mode starts from nothing rather
     * than from a highlight left over from before.</p>
     *
     * @param on whether select mode should be on
     */
    void setSelectMode(boolean on) {
        if (selectMode == on) {
            return;
        }
        selectMode = on;
        clear();
        repaint.request();
    }

    /** Turns select mode on when it is off, and off when it is on. */
    void toggleSelectMode() {
        setSelectMode(!selectMode);
    }

    /**
     * Copies the selection in response to an explicit chord. Never quits the shell: with nothing
     * selected it says so instead.
     */
    void copy() {
        if (hasText() && !console.documentLines().isEmpty()) {
            clipboard.copy(selection.extract(console.documentLines()));
        } else {
            clipboard.nothingSelected();
        }
    }

    /** Copies the selection, then drops it, so the next press of the same chord does its other job. */
    void copyThenClear() {
        copy();
        clear();
    }
}
