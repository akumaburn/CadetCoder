package com.eonmux.cadetcoder.commands;

import java.util.List;

/**
 * Moving about the console: scrolling, paging, jumping to either end, and focusing one result or
 * one piece of background work instead of the whole transcript.
 *
 * <p>Tab cycles WORKERS AND JOBS rather than transcript sections. Sections are one per command and
 * one per sub-heading, and an agent loop emits a sub-heading per iteration, so Tab over sections
 * walks "Iteration 1, Iteration 2, ..." past the thing anyone actually wants to look at. Both kinds of
 * background work are the case with no other route at all: a worker's output is collected per
 * worker instead of streamed, a job's belongs to another process entirely, and
 * {@code workers show <n>} and {@code job output <id>} both need a free prompt -- which during a
 * blocking run means interrupting the very thing you wanted to watch. F5 lists them together.</p>
 *
 * <p>Runs on the render thread, which is the only thread that handles keys and the mouse.</p>
 */
final class ShellNavigation {

    private final ShellConsoleView console;
    private final ShellSelection   selection;
    private final ShellFlash       flash;
    private final ShellRepaint     repaint;

    /**
     * @param console   where the console is and what it has focused
     * @param selection a drag in progress, which scrolling must carry with it
     * @param flash     where "nothing is running" is said
     * @param repaint   asked for a redraw whenever the view moves
     */
    ShellNavigation(ShellConsoleView console, ShellSelection selection, ShellFlash flash,
                    ShellRepaint repaint) {
        this.console   = console;
        this.selection = selection;
        this.flash     = flash;
        this.repaint   = repaint;
    }

    /**
     * Scrolls whichever region the console is showing.
     *
     * <p>The wheel works mid-drag, and it is the quick way to cover a long stretch: scroll to where
     * you want the selection to end, then move the pointer there. It must not release the hold the
     * drag put on the view, or the transcript snaps back to its newest line and every row moves out
     * from under the anchor.</p>
     *
     * @param lines negative for up, positive for down
     */
    void scrollBy(int lines) {
        if (console.isFocused()) {
            console.focusScrollBy(lines);
        } else if (selection.isSelecting()) {
            console.scrollWhileHeld(lines);
            selection.followPointer();
        } else {
            console.scrollLines(lines);
        }
        repaint.request();
    }

    /** Page Up: a screenful towards the oldest line. */
    void pageUp() {
        scrollBy(-console.page());
    }

    /** Page Down: a screenful towards the newest line. */
    void pageDown() {
        scrollBy(console.page());
    }

    /** Ctrl+Home: to the start of the focused result, or of the whole transcript. */
    void goTop() {
        if (console.isFocused()) {
            console.focusTop();
        } else {
            console.jumpToTop();
        }
        repaint.request();
    }

    /** Ctrl+End: to the end of the focused result, or of the whole transcript, and follow it. */
    void goTail() {
        if (console.isFocused()) {
            console.focusTail();
        } else {
            console.followTail();
        }
        repaint.request();
    }

    /**
     * Up or Down, when the console has a use for it: it picks a line of the overview, or scrolls a
     * focused region by one line.
     *
     * <p>The overview is a list of things to open, so Up and Down pick one. Scrolling it would be
     * the same key doing nothing on a list that fits, which is most of them.</p>
     *
     * @param direction -1 for up, 1 for down
     * @return whether the console took the key; when it did not, Up and Down are the input line's
     */
    boolean lineBy(int direction) {
        if (showingOverview()) {
            console.moveOverviewRow(direction, console.background().rows().size());
            repaint.request();
            return true;
        }
        if (console.isFocused()) {
            console.focusScrollBy(direction);
            repaint.request();
            return true;
        }
        return false;
    }

    /** Tab: focuses the first worker or job, or moves to the next one. */
    void focusNext() {
        if (!console.enterOrMoveFocus(1, console.background().all())) {
            flash.show("Nothing is running. F5 lists workers and jobs");
            return;
        }
        selection.clear(); // a live-mode selection has no meaning once one pane is isolated
        repaint.request();
    }

    /**
     * Shows every worker and every job at once.
     *
     * <p>Opened even when there is nothing to list, which is an answer rather than a refusal:
     * "nothing is running" is the thing a reader wanted to know, and flashing it in the corner
     * would be gone before the next glance.</p>
     */
    void openOverview() {
        console.openOverview();
        selection.clear();
        repaint.request();
    }

    /**
     * Opens whichever line of the overview is picked out.
     *
     * @return whether a pane was opened
     */
    boolean openSelectedPane() {
        List<BackgroundPanes.Row> rows = console.background().rows();
        int row = console.overviewRow();
        if (row < 0 || row >= rows.size()) {
            return false;
        }
        console.focusOn(rows.get(row).pane());
        repaint.request();
        return true;
    }

    /** @return whether the console is showing the list of workers and jobs */
    boolean showingOverview() {
        return console.isFocused() && console.focusedPane() != null
               && console.focusedPane().isOverview();
    }

    /** Returns to the live transcript, if anything was focused. */
    void exitFocus() {
        if (console.exitFocus()) {
            repaint.request();
        }
    }
}
