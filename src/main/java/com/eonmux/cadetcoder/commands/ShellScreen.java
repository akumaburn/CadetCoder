package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.ActiveThemes;
import com.eonmux.cadetcoder.ui.Glyphs;
import com.eonmux.cadetcoder.ui.TuiTheme;

import dev.tamboui.layout.Constraint;
import dev.tamboui.layout.Layout;
import dev.tamboui.layout.Rect;
import dev.tamboui.terminal.Frame;

import java.util.List;

/**
 * One frame of the shell: the four regions stacked top to bottom, or the help overlay over all of
 * them.
 *
 * <p>Each region draws itself; this lays them out and hands each one what it is drawn from this
 * frame. Nothing here is kept between frames, so a frame is always drawn from the shell's state as
 * it is at that moment.</p>
 *
 * <p>Runs on the render thread. What it reads that other threads write -- whether a command runs,
 * what it has printed -- is published by the parts that own it.</p>
 */
final class ShellScreen {

    /**
     * What a frame is drawn from.
     *
     * @param transcript what has been printed, for the focused result's position
     * @param console    where the console is scrolled and focused
     * @param selection  the text selected in the transcript
     * @param activity   whether a command is running, and what the header says about it
     * @param editor     the line being typed
     * @param flash      the transient notice in the console's corner
     * @param prompt     a running command's question, while one is waiting for the answer
     */
    record Sources(ShellTranscript transcript, ShellConsoleView console, ShellSelection selection,
                   ShellActivity activity, ShellLineEditor editor, ShellFlash flash,
                   PromptHandshake prompt) {
    }

    private final Sources              from;
    private final ShellHelp            help;

    /** The top line: model, branch, rates, and what is running. */
    private final ShellHeaderBar       header;
    private final ShellConsoleRenderer consoleRenderer;

    /** The keys that move the console, under a divider of their own. */
    private final ShellStatusBar       status;

    /** The bottom region: what is being typed, and what it is being typed in answer to. */
    private final ShellInputLine       inputLine;

    /**
     * How the screen is labelled and drawn.
     *
     * @param glyphs the marks this terminal can draw
     * @param title  what the header calls the application
     */
    record Look(Glyphs glyphs, String title) {
    }

    /** The themes in force in the run; each frame is drawn in the shell's. */
    private final ActiveThemes themes;

    /**
     * @param from     what a frame is drawn from
     * @param help     the help panel, drawn over everything while it is open
     * @param look     the marks this terminal can draw, and what the header calls the application
     * @param settings the theme each frame is drawn in, the permission mode the status bar shows,
     *                 the model the header names, and the timers and jobs it counts
     */
    ShellScreen(Sources from, ShellHelp help, Look look, ShellSettings settings) {
        Glyphs glyphs        = look.glyphs();
        this.from            = from;
        this.help            = help;
        this.themes          = settings.themes();
        this.header          = new ShellHeaderBar(glyphs, look.title(), settings);
        this.consoleRenderer = new ShellConsoleRenderer(from.transcript(), from.console(), glyphs);
        this.status          = new ShellStatusBar(glyphs, settings.safeguards().modes()::current);
        this.inputLine       = new ShellInputLine(glyphs);
    }

    /** Reads the git branch the header shows again, for a command that may have changed it. */
    void refreshBranch() {
        header.refreshBranch();
    }

    /**
     * Draws one frame.
     *
     * @param frame the frame to draw into
     */
    void render(Frame frame) {
        TuiTheme theme = themes.shellTheme();
        Rect     area  = frame.area();

        if (help.isVisible()) {
            help.render(frame, area, theme);
            return;
        }

        // The input region carries a divider, its heading and the field itself; the row added for
        // the divider comes out of the console rather than out of the field.
        List<Rect> rows = Layout.vertical()
                .constraints(Constraint.length(1), Constraint.fill(),
                        Constraint.length(2), Constraint.length(4))
                .split(area);

        ShellActivity activity = from.activity();
        header.render(frame, rows.get(0), theme,
                      activity.isProcessing() ? activity::liveStatus : null);
        consoleRenderer.render(frame, rows.get(1), theme, consoleView());
        status.render(frame, rows.get(2), theme, statusView());
        inputLine.render(frame, rows.get(3), theme, from.editor().view());
    }

    /** What the console has to be drawn from this frame, beyond the transcript and the scroll. */
    private ShellConsoleRenderer.View consoleView() {
        ShellSelection selection = from.selection();
        return new ShellConsoleRenderer.View(selection.model(), selection.isSelectMode(),
                                             from.activity().spinnerFrame(), corner());
    }

    /**
     * What the console's top-right corner says: where you are in the view.
     *
     * <p>Worked out by the status bar, which is where this text has always been written, and drawn
     * in the console's own corner. While a result is focused the heading on the left of that row
     * already names it, so the corner is left to a transient notice.</p>
     *
     * @return the label, or empty when the heading already says it
     */
    private String corner() {
        if (from.console().isFocused() && !from.flash().isShowing()) {
            return "";
        }
        return status.state(statusView());
    }

    /** What the bottom line has to say about where the console currently is. */
    private ShellStatusBar.View statusView() {
        ShellConsoleView console = from.console();
        return new ShellStatusBar.View(from.flash().current(), from.prompt().isActive(),
                                       from.selection().isSelectMode(),
                                       status.focusOf(console, from.transcript()),
                                       console.isFollowingTail(), console.scroll(),
                                       console.maxScroll());
    }
}
