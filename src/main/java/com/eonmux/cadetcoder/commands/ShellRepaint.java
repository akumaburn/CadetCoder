package com.eonmux.cadetcoder.commands;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Whether the shell has something new to draw.
 *
 * <p>Asked for from anywhere -- a key handler, a command thread printing output, a prompt being
 * opened -- and answered once, on the render thread's next tick. One flag shared by every part of
 * the shell, so a part that changed what is on screen says so without knowing who draws it.</p>
 *
 * <p>Thread-safe: requests and the tick that takes them may be on different threads, and a request
 * made while the tick is reading is not lost.</p>
 */
final class ShellRepaint {

    private final AtomicBoolean requested = new AtomicBoolean();

    /** Asks for the screen to be drawn again on the next tick. */
    void request() {
        requested.set(true);
    }

    /**
     * Takes the request, if there is one.
     *
     * @return whether a redraw was asked for since the last time this was called
     */
    boolean take() {
        return requested.getAndSet(false);
    }
}
