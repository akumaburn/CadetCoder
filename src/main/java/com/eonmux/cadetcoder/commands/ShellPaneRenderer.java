package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.agents.WorkerRun;
import com.eonmux.cadetcoder.agents.WorkerTask;
import com.eonmux.cadetcoder.jobs.BackgroundJob;
import com.eonmux.cadetcoder.ui.CollapsedOutput;
import com.eonmux.cadetcoder.ui.Glyphs;
import com.eonmux.cadetcoder.ui.MarkdownRenderer;
import com.eonmux.cadetcoder.ui.TuiTheme;

import dev.tamboui.layout.Rect;
import dev.tamboui.style.Style;
import dev.tamboui.terminal.Frame;
import dev.tamboui.text.Line;
import dev.tamboui.widgets.block.Block;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.IntFunction;

/**
 * Draws what fills the console in place of the live transcript: one worker, one job, or the
 * overview of all of them -- and, handed its lines, one focused result.
 *
 * <h2>Why these share a drawing</h2>
 *
 * <p>Every focused region is the same shape: a heading over a borderless body that scrolls by the
 * console's focus position and follows its tail while the work is live. If each of the four spelt
 * that out for itself, a change to how a focused region is laid out would have to be made four
 * times to be made at all. {@link #drawFocused} is the one copy; what differs between them is only
 * the heading and the lines, which is what a {@link Pane} carries.</p>
 *
 * <p>Holds no state of its own between frames: everything it draws is read from the registries of
 * workers and jobs, and where it is scrolled to is the console view's. Runs on the render
 * thread.</p>
 */
final class ShellPaneRenderer {

    private final ShellConsoleView console;
    private final Glyphs           glyphs;

    /**
     * What one focused region shows.
     *
     * @param heading the heading's text, given the columns its row has
     * @param body    the lines to draw, given the columns the text area has
     */
    record Pane(IntFunction<String> heading, IntFunction<List<Line>> body) {
    }

    /**
     * @param console where the console is scrolled to and what is focused
     * @param glyphs  the marks this terminal can draw
     */
    ShellPaneRenderer(ShellConsoleView console, Glyphs glyphs) {
        this.console = console;
        this.glyphs  = glyphs;
    }

    /**
     * Draws whichever piece of background work is focused.
     *
     * @param frame the frame being built
     * @param rect  the region the console occupies
     * @param theme the active theme
     * @param view  the frame's mode flags
     * @return whether one was drawn; {@code false} when what was focused is no longer there
     */
    boolean render(Frame frame, Rect rect, TuiTheme theme, ShellConsoleRenderer.View view) {
        BackgroundPane pane = console.focusedPane();
        Optional<Pane> shown = switch (pane.kind()) {
            case OVERVIEW -> Optional.of(overview(theme, view));
            case WORKER -> worker(pane.worker(), theme, view);
            case JOB -> job(pane.job(), theme, view);
        };
        if (shown.isEmpty()) {
            console.forgetPane();
            return false;
        }
        drawFocused(frame, rect, theme, shown.get());
        return true;
    }

    /**
     * Draws one focused region: its heading, and its body from the focus scroll down.
     *
     * @param frame the frame being built
     * @param rect  the region the console occupies
     * @param theme the active theme
     * @param pane  what the region shows
     */
    void drawFocused(Frame frame, Rect rect, TuiTheme theme, Pane pane) {
        Style borderStyle = ShellWidgets.nonNull(theme == null ? null : theme.getAccent1());
        Style windowStyle = ShellWidgets.nonNull(theme == null ? null : theme.getWindowBackground());
        Style normalStyle = ShellWidgets.nonNull(theme == null ? null : theme.getTextNormal());

        List<Rect> region = ShellWidgets.titledRegion(rect);
        ShellWidgets.sectionTitle(frame, region.get(0), pane.heading().apply(region.get(0).width()),
                                  borderStyle);

        Block block    = ShellWidgets.consoleBlock(windowStyle);
        Rect  content  = region.get(1);
        Rect  textArea = block.inner(content);
        console.setViewportHeight(textArea.height());

        List<Line> lines  = pane.body().apply(textArea.width());
        int        scroll = console.resolveFocusScroll(lines.size(), textArea.height());

        frame.renderWidget(ShellWidgets.paragraph(lines, block, normalStyle, scroll), content);
    }

    /**
     * The list of every worker and every job.
     *
     * <p>Always shown, even with nothing to list. A list that vanished when the last job ended
     * would drop the reader back into the transcript at the moment they were reading why it
     * ended.</p>
     */
    private Pane overview(TuiTheme theme, ShellConsoleRenderer.View view) {
        List<BackgroundPanes.Row> rows  = console.background().rows();
        String                    title = " " + glyphs.focusMark() + " Background work  ("
                                          + rows.size() + ") ";
        return new Pane(width -> ShellHeadings.headingRow(title, view.corner(), width),
                        width -> new MarkdownRenderer(theme, glyphs)
                                .render(overviewLines(rows, console.overviewRow()), width));
    }

    /**
     * The overview's text, headed by kind and with one line picked out.
     *
     * @param rows     what there is to list
     * @param selected which line is picked out
     * @return the lines to draw
     */
    List<String> overviewLines(List<BackgroundPanes.Row> rows, int selected) {
        if (rows.isEmpty()) {
            return List.of("Nothing is running.",
                           "",
                           "`agent` starts workers; `job start <command>` starts a job.");
        }
        List<String> lines  = new ArrayList<>();
        boolean      onJobs = false;
        for (int i = 0; i < rows.size(); i++) {
            BackgroundPanes.Row row = rows.get(i);
            if (lines.isEmpty()) {
                lines.add(row.pane().isJob() ? "Jobs" : "Workers");
                onJobs = row.pane().isJob();
            } else if (row.pane().isJob() && !onJobs) {
                lines.add("");
                lines.add("Jobs");
                onJobs = true;
            }
            String lead = i == selected ? " " + glyphs.focusMark() + " " : "   ";
            lines.add(overviewLine(row, lead));
        }
        return lines;
    }

    /** One row of the overview, after the lead that marks the one picked out. */
    private String overviewLine(BackgroundPanes.Row row, String lead) {
        return lead
               + mark(row.liveness(), 0) + " "
               + ShellLabels.safeTitle(row.name(), glyphs.ellipsis()) + "  "
               + row.state() + "  " + row.detail();
    }

    /**
     * @param liveness     how a piece of work is doing
     * @param spinnerFrame which phase a running mark is on
     * @return the mark for it
     */
    private String mark(BackgroundPanes.Liveness liveness, int spinnerFrame) {
        return switch (liveness) {
            case RUNNING -> glyphs.spinner(spinnerFrame);
            case DONE -> glyphs.ok();
            case STOPPED -> glyphs.bullet();
            case FAILED -> glyphs.dash();
        };
    }

    /** Where the focused work is among all of it, as the heading's {@code (2/5)}. */
    private String position() {
        List<BackgroundPane> panes = console.background().all();
        int at = panes.indexOf(console.focusedPane()) + 1;
        return "  (" + Math.max(1, at) + "/" + panes.size() + ") ";
    }

    /**
     * One background job's output, live.
     *
     * <p>Read through {@code job.output().since(...)}, which leaves the job's own cursor alone.
     * {@code BackgroundJob.readNew} would not: there is one cursor per job, so watching a job here
     * would consume the lines {@code job output} and the model's own notice were going to show.
     * Watching something must not change it.</p>
     *
     * @return the pane, or empty when the focused id is no longer a job
     */
    private Optional<Pane> job(String id, TuiTheme theme, ShellConsoleRenderer.View view) {
        Optional<BackgroundJob> found = console.background().job(id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        BackgroundJob job = found.get();
        BackgroundPanes.Liveness liveness = BackgroundPanes.liveness(job);
        String state = liveness == BackgroundPanes.Liveness.RUNNING
                       ? glyphs.spinner(view.spinnerFrame())
                       : mark(liveness, view.spinnerFrame());
        String title = " " + glyphs.focusMark() + " " + state + " " + job.id() + "  "
                + BackgroundPanes.state(job) + " " + BackgroundPanes.spoken(job.runtime()) + " "
                + glyphs.dash() + " " + ShellLabels.safeTitle(job.command(), glyphs.ellipsis())
                + position();
        return Optional.of(new Pane(width -> title, width -> jobLines(job, theme, width)));
    }

    /** What a job has printed, or which of two opposite reasons there is nothing yet. */
    private List<Line> jobLines(BackgroundJob job, TuiTheme theme, int width) {
        List<String> output = job.output().since(0, 0);
        if (output.isEmpty()) {
            // Distinguished, because they mean opposite things: one job is still warming up and the
            // other has finished with nothing to say.
            output = List.of(job.isDone() ? "This job produced no output."
                                          : "Started; nothing printed yet.");
        }
        return new MarkdownRenderer(theme, glyphs).render(output, width);
    }

    /**
     * One worker's transcript, live.
     *
     * <p>The lines are the worker's own, verbatim: they already carry the markers an agent run
     * prints, and re-decorating them here would stamp a second glyph onto every line of a nested
     * run. The heading carries what the lines cannot say for themselves — which worker this is, what
     * it was asked to do, and whether it is still going.</p>
     *
     * @return the pane, or empty when the focused number no longer exists
     */
    private Optional<Pane> worker(int worker, TuiTheme theme, ShellConsoleRenderer.View view) {
        Optional<WorkerRun> run = console.background().workers();
        Optional<WorkerTask> task = run.flatMap(r -> r.taskFor(worker));
        if (task.isEmpty()) {
            return Optional.empty();
        }
        String state = run.get().resultFor(worker)
                .map(r -> switch (r.status()) {
                    case COMPLETED -> glyphs.ok();
                    case INTERRUPTED -> glyphs.bullet();
                    default -> glyphs.dash();
                })
                .orElseGet(() -> glyphs.spinner(view.spinnerFrame()));
        String title = " " + glyphs.focusMark() + " " + state + " " + task.get().name() + " "
                + glyphs.dash() + " " + ShellLabels.safeTitle(task.get().label(), glyphs.ellipsis())
                + position();
        return Optional.of(new Pane(width -> title,
                                    width -> workerLines(run.get(), worker, theme, width)));
    }

    /** What a worker has printed, or which of two opposite reasons there is nothing yet. */
    private List<Line> workerLines(WorkerRun run, int worker, TuiTheme theme, int width) {
        List<String> output = CollapsedOutput.expanded(run.outputSoFar(worker));
        if (output.isEmpty()) {
            // Distinguished, because they mean opposite things: one worker is still warming up and
            // the other has finished with nothing to say.
            output = List.of(run.resultFor(worker).isPresent()
                             ? "This worker produced no output."
                             : "Started; nothing printed yet.");
        }
        return new MarkdownRenderer(theme, glyphs).render(output, width);
    }
}
