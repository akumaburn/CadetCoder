package com.eonmux.cadetcoder.commands;

/**
 * A short notice in the console's corner -- "copied 42 chars", "nothing selected" -- that clears
 * itself after a few ticks.
 *
 * <p>Counted in render ticks rather than timed, because the tick is what draws it: a notice is up
 * for as many frames as it was given, however busy the machine is.</p>
 *
 * <p>Thread-safe for its readers: the message and its count are read by the render thread and set
 * from the key path, which is the same thread; a command thread never sets one.</p>
 */
final class ShellFlash {

    /** How long a notice stays up, in ticks: two seconds at the shell's tick rate. */
    static final int TICKS = 20;

    private final ShellRepaint repaint;

    private volatile String message;
    private volatile int    ticks;

    /**
     * @param repaint asked for a redraw whenever the notice changes
     */
    ShellFlash(ShellRepaint repaint) {
        this.repaint = repaint;
    }

    /**
     * Shows a notice for {@link #TICKS} ticks.
     *
     * @param text what to say; {@code null} or empty shows nothing
     */
    void show(String text) {
        message = text == null || text.isEmpty() ? null : text;
        ticks   = TICKS;
        repaint.request();
    }

    /**
     * Counts one tick off the notice, clearing it when its time is up.
     *
     * @return whether a notice was up, and so the screen needs drawing again
     */
    boolean tick() {
        if (ticks <= 0) {
            return false;
        }
        ticks--;
        if (ticks == 0) {
            message = null;
        }
        return true;
    }

    /** @return the notice while it is up, or {@code null} */
    String current() {
        return ticks > 0 ? message : null;
    }

    /** @return whether a notice with something to say is up */
    boolean isShowing() {
        String shown = message;
        return ticks > 0 && shown != null && !shown.isEmpty();
    }
}
