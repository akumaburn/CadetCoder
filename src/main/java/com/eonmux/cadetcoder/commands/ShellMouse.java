package com.eonmux.cadetcoder.commands;

import dev.tamboui.tui.event.MouseEvent;

/**
 * What a mouse report does to the console: the wheel scrolls it, a drag selects in it, and a click
 * opens the result under the pointer.
 *
 * <p>What a report MEANS is {@link ShellPointer}'s to decide, where it can be asked without a
 * terminal; this carries it out against the selection and the view.</p>
 *
 * <p>Runs on the render thread, which is the only thread that handles the mouse.</p>
 */
final class ShellMouse {

    private final ShellSelection  selection;
    private final ShellNavigation navigation;
    private final PromptHandshake prompt;

    /**
     * @param selection  what a drag selects, and what a release copies
     * @param navigation what the wheel scrolls
     * @param prompt     a running command's question, while one is waiting for the answer
     */
    ShellMouse(ShellSelection selection, ShellNavigation navigation, PromptHandshake prompt) {
        this.selection  = selection;
        this.navigation = navigation;
        this.prompt     = prompt;
    }

    /**
     * Carries out one mouse report.
     *
     * @param m the report
     * @return whether the report was the shell's, and so the screen needs drawing again
     */
    boolean onMouse(MouseEvent m) {
        switch (ShellPointer.classify(m, selection.pointerState(prompt))) {
            case SCROLL_UP -> navigation.scrollBy(-ShellPointer.WHEEL_LINES);
            case SCROLL_DOWN -> navigation.scrollBy(ShellPointer.WHEEL_LINES);
            case BEGIN_SELECT -> selection.begin(m);
            case EXTEND_SELECT -> selection.extend(m);
            case COPY_SELECTION -> selection.release();
            case ABANDON_SELECT -> selection.abandon();
            case CONSUME -> { }
            case CLICK -> {
                return selection.click();
            }
            default -> {
                return false;
            }
        }
        return true;
    }
}
