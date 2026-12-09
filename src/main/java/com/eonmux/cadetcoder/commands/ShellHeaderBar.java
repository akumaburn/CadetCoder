package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.Glyphs;
import com.eonmux.cadetcoder.ui.TuiTheme;

import dev.tamboui.layout.Constraint;
import dev.tamboui.layout.Layout;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.Style;
import dev.tamboui.terminal.Frame;

import java.util.List;
import java.util.function.IntFunction;

/**
 * The shell's top line: which model is answering, on which branch, at what rate, and -- while a
 * request is in flight -- what it is doing.
 *
 * <h2>Why everything that moves is in one corner</h2>
 *
 * <p>Model, branch, rates and the live indicator all describe the same run. Split across the two
 * ends of the bar, the moving part sits at one end and the context it belongs to at the other, so
 * following a run means reading both ends of one line at once. So they are one group, and the
 * application's name -- decoration that never changes -- is what gives way when the terminal is
 * too narrow to hold both.</p>
 *
 * <h2>Why the live indicator is budgeted first</h2>
 *
 * <p>Measuring only the timing group lets a long provider/model name run the bar past its own
 * width, and the paragraph widget clips the far end -- the spinner and the timings, on exactly
 * the narrow terminal where they matter most. The indicator takes what it needs and the context
 * takes what is left. What the context says is {@link ShellHeaderContext}'s to decide.</p>
 *
 * <p>Thread-safe: the render thread draws the bar while a command thread refreshes the branch, and
 * the branch is the only state that changes.</p>
 */
final class ShellHeaderBar {

    private final Glyphs glyphs;
    private final String appLabel;

    /** Cached because reading it means touching the filesystem, and a frame is drawn per tick. */
    private volatile String branch = "";

    /**
     * The model settings, read on every frame for the model the header names; the request metrics,
     * whose throughput it shows; and the session's timers and jobs, which it counts.
     */
    private final ShellSettings settings;

    /**
     * @param glyphs   what draws the separators, degraded for the terminal
     * @param appLabel the application's name and version, without padding
     * @param settings the model settings, read on every frame for the model the header names; the
     *                 request metrics, whose throughput it shows; and the session's timers and
     *                 jobs, which it counts
     */
    ShellHeaderBar(Glyphs glyphs, String appLabel, ShellSettings settings) {
        if (glyphs == null || appLabel == null || settings == null) {
            throw new IllegalArgumentException("the header bar needs glyphs, something to call the"
                                               + " application, and the shell's settings");
        }
        this.glyphs   = glyphs;
        this.appLabel = appLabel;
        this.settings = settings;
    }

    /** The branch as of the last refresh; empty outside a repository. */
    String branch() {
        return branch;
    }

    /** Re-reads the branch, which a command may have changed. */
    void refreshBranch() {
        branch = ShellHeaderContext.readGitBranch();
    }

    /**
     * Draws the bar.
     *
     * @param frame the frame being built
     * @param rect  the single row it occupies
     * @param theme what colours it
     * @param live  what the in-flight indicator says, given the columns it may use, or {@code null}
     *              when nothing is running
     */
    void render(Frame frame, Rect rect, TuiTheme theme, IntFunction<String> live) {
        if (rect.width() <= 0 || rect.height() <= 0) {
            return;
        }
        Style titleStyle = ShellWidgets.nonNull(theme == null ? null : theme.getWindowTitle());
        Style ctxStyle   = ShellWidgets.nonNull(theme == null ? null : theme.getStatus());

        String right  = " " + rightGroup(rect.width(), live) + " ";
        int    rightW = Math.min(right.length(), rect.width());

        String padded = " " + appLabel + " ";
        int    leftW  = Math.max(0, rect.width() - rightW);
        String left   = leftW >= padded.length() ? padded : "";

        List<Rect> columns = Layout.horizontal()
                .constraints(Constraint.fill(), Constraint.length(rightW))
                .split(rect);

        frame.renderWidget(
                ShellWidgets.bar(ShellColumns.padRightTo(left, columns.get(0).width()), titleStyle),
                columns.get(0));
        frame.renderWidget(ShellWidgets.bar(right, ctxStyle), columns.get(1));
    }

    /**
     * The right-hand group: model, branch, rates, and the live indicator beside them.
     *
     * @param width the columns available to the whole bar
     * @param live  what the in-flight indicator says, or {@code null} when nothing is running
     * @return the text, without the padding spaces {@link #render} adds
     */
    String rightGroup(int width, IntFunction<String> live) {
        int budget = Math.max(0, width - 2); // the spaces the caller pads the group with
        if (live == null) {
            return context(budget);
        }
        String separator = separator();
        String indicator = live.apply(budget);
        String context   = context(Math.max(0, budget - indicator.length() - separator.length()));
        return composeRight(context, indicator, separator);
    }

    /**
     * Joins the bar's right-hand pieces.
     *
     * @param context   the model and branch, always shown
     * @param live      the in-flight indicator, empty when idle
     * @param separator what goes between them
     * @return the joined text
     */
    static String composeRight(String context, String live, String separator) {
        String shown = context == null ? "" : context;
        if (live == null || live.isEmpty()) {
            return shown;
        }
        return shown.isEmpty() ? live : shown + separator + live;
    }

    /**
     * The stable half: which model is answering, on which branch, at what rate.
     *
     * @param width the columns available to this group
     * @return the text, empty when there is no room for even the model
     */
    String context(int width) {
        return ShellHeaderContext.current(branch, settings)
                .fit(separator(), width, text -> ShellLabels.elide(text, width, glyphs.ellipsis()));
    }

    private String separator() {
        return "  " + glyphs.bullet() + "  ";
    }
}
