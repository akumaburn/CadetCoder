package com.eonmux.cadetcoder.commands;

import java.util.List;

/**
 * What the last drawn frame of the live transcript put on which terminal row, so a click or a drag
 * can be mapped back through what was actually shown.
 *
 * <p>Immutable: the draw publishes a new one every frame and the event path reads whichever was
 * published last, so a click is never resolved against half of one frame and half of the next.
 * Moving the view under a drag publishes a copy scrolled to the new position rather than changing
 * this one.</p>
 *
 * <p>Plain numbers rather than TUI types, for the same reason {@link ShellConsoleView} has none: the
 * arithmetic needs no terminal to be asked about.</p>
 *
 * @param lines  the raw text of every rendered line, in order
 * @param owners the transcript segment owning each of those lines; none before anything was drawn
 * @param top    the content area's first terminal row
 * @param left   its first terminal column
 * @param width  its width in columns
 * @param height its height in rows
 * @param scroll how many lines were hidden above the top; a negative count is taken as none
 */
record ShellHitMap(List<String> lines, int[] owners, int top, int left, int width, int height,
                   int scroll) {

    /** What is under the pointer before any frame has been drawn: nothing. */
    static final ShellHitMap NONE = new ShellHitMap(List.of(), new int[0], 0, 0, 0, 0, 0);

    /**
     * Settles what was drawn.
     *
     * <p>The scroll is floored at zero here rather than in each reader: a frame that hid a negative
     * number of lines is not a frame, and a row resolved from one would index behind the start of
     * the document -- differently in each reader, since only one of them bounds-checks. The owners
     * are copied, so a renderer reusing its array for the next frame cannot change this one.</p>
     */
    ShellHitMap {
        lines  = lines == null ? List.of() : lines;
        owners = owners == null ? new int[0] : owners.clone();
        scroll = Math.max(0, scroll);
    }

    /** @return the owner of each rendered line, as a copy; empty before anything was drawn */
    @Override
    public int[] owners() {
        return owners.clone();
    }

    /**
     * The same frame, scrolled to another position.
     *
     * @param lines hidden above the top
     * @return the moved map
     */
    ShellHitMap scrolledTo(int lines) {
        return new ShellHitMap(this.lines, owners, top, left, width, height, lines);
    }

    /** Whether anything is on screen that a pointer could land on. */
    private boolean isBlank() {
        return owners.length == 0 || lines.isEmpty();
    }

    /**
     * The document row under a terminal row, clamped to the content.
     *
     * <p>An empty console has no rows, so a click in one lands on nothing, not on row
     * zero: {@code Math.max(0, size() - 1)} floors an empty document's last row at zero rather than
     * at "there is none", so a click on the blank console after {@code Ctrl+L} would begin a
     * selection over no text and, with it, freeze auto-follow. Nothing on screen says why, and the
     * next output to arrive scrolls past unseen -- which reads exactly like a hang.</p>
     *
     * @param y the terminal row
     * @return the row, or {@link ShellConsoleView#NOTHING} when the cell is outside the console or
     *         it is empty
     */
    int rowAt(int y) {
        if (isBlank() || y < top || y >= top + height) {
            return ShellConsoleView.NOTHING;
        }
        return Math.min(scroll + (y - top), lines.size() - 1);
    }

    /**
     * The document row a drag at this terminal row is pointing at, clamped into the visible window.
     *
     * <p>Where {@link #rowAt(int)} answers "nothing" outside the console, this answers with the
     * nearest row on screen. A drag is allowed to leave the console -- the terminal keeps reporting
     * it anywhere in its window while the button is down -- and the far end of the selection has to
     * keep moving when it does, or pulling past the edge selects nothing further however far the
     * view scrolls.</p>
     *
     * @param y the terminal row
     * @return the row, or {@link ShellConsoleView#NOTHING} when there is no document
     */
    int rowNear(int y) {
        if (isBlank()) {
            return ShellConsoleView.NOTHING;
        }
        int offset = Math.max(0, Math.min(y - top, Math.max(0, height - 1)));
        return Math.min(scroll + offset, lines.size() - 1);
    }

    /**
     * How far a drag at this terminal row asks the transcript to move.
     *
     * <p>The first and last rows of the console are the trigger, and the pull grows with the
     * distance past them. That distance is the only thing the user can vary: the terminal reports a
     * drag anywhere in its window, so the pointer can sit several rows below the console over the
     * input line and the status bar, but no further.</p>
     *
     * @param y        the terminal row
     * @param maxLines the most one drag tick may scroll
     * @return lines to scroll, negative for older lines; {@code 0} to stay where it is
     */
    int dragScrollLines(int y, int maxLines) {
        if (isBlank() || height <= 0) {
            return 0;
        }
        int last = top + height - 1;
        if (y <= top) {
            return -Math.min(1 + (top - y), maxLines);
        }
        if (y >= last) {
            return Math.min(1 + (y - last), maxLines);
        }
        return 0;
    }

    /**
     * The document column under a terminal column.
     *
     * @param x the terminal column
     * @return the column, never negative
     */
    int columnAt(int x) {
        int column = x - left;
        return column < 0 ? 0 : column;
    }

    /**
     * The transcript segment drawn under a terminal cell.
     *
     * @param x the terminal column
     * @param y the terminal row
     * @return the segment's id, or {@link ShellConsoleView#NOTHING} when the cell shows none
     */
    int segmentAt(int x, int y) {
        if (x < left || x >= left + width || y < top || y >= top + height) {
            return ShellConsoleView.NOTHING;
        }
        int row = scroll + (y - top);
        if (row >= owners.length || owners[row] < 0) {
            return ShellConsoleView.NOTHING;
        }
        return owners[row];
    }
}
