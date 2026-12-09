package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.Glyphs;

/**
 * Copies text out of the shell, and says how much was copied.
 *
 * <p>The count is the point of the notice: the two routes the copy takes report nothing back, so a
 * number the user can compare against what they highlighted is the only confirmation there is that
 * anything was copied at all.</p>
 *
 * <p>Runs on the render thread, which handles every key and mouse report that copies.</p>
 */
final class ShellClipboard {

    private final ShellTerminal terminal;
    private final ShellFlash    flash;
    private final Glyphs        glyphs;

    /**
     * @param terminal where the text is sent
     * @param flash    where the count is said
     * @param glyphs   the marks this terminal can draw
     */
    ShellClipboard(ShellTerminal terminal, ShellFlash flash, Glyphs glyphs) {
        this.terminal = terminal;
        this.flash    = flash;
        this.glyphs   = glyphs;
    }

    /**
     * Copies text to the clipboard and says how many characters went.
     *
     * @param text what to copy; nothing happens for {@code null} or empty text
     */
    void copy(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        terminal.copy(text);
        int n = text.length();
        flash.show(glyphs.ok() + " copied " + n + (n == 1 ? " char" : " chars"));
    }

    /** Says that a copy was asked for with nothing selected, and how to select something. */
    void nothingSelected() {
        flash.show(glyphs.bullet() + " nothing selected " + glyphs.dash() + " drag to select first");
    }
}
