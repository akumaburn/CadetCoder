package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.agents.WorkerRegistry;
import com.eonmux.cadetcoder.ai.metrics.RequestMetricsRecorder;
import com.eonmux.cadetcoder.ui.Glyphs;
import com.eonmux.cadetcoder.util.InterruptSignal;

/**
 * Whether the shell is busy, and with what: the command running, whether it has been asked to
 * stop, the spinner's phase, and the one line in the header that says what is happening.
 *
 * <h2>Why "stopping" is not "stopped"</h2>
 *
 * <p>An interrupt is a request. The command thread is still running until it notices, so the shell
 * stays busy -- and refuses a new line -- until the thread itself says it has finished. See
 * {@link InteractiveShell#classifyNewCommand}.</p>
 *
 * <p>Thread-safe: a command thread starts and ends a run while the render thread reads it each
 * frame, and every field either side reads is {@code volatile}.</p>
 */
final class ShellActivity {

    private final Glyphs          glyphs;
    private final ShellTranscript transcript;
    private final PromptHandshake prompt;
    /** The request in flight and the lines queued behind it, which the status line shows. */
    private final Pending         pending;

    private volatile boolean processing;
    private volatile boolean interruptRequested;
    private volatile int     spinnerFrame;

    /**
     * What the status line says between pressing Enter and the running command printing its first
     * sub-header. Resolved once, at Enter, because the label must not depend on execution having
     * started.
     */
    private volatile String initialActivity = "";

    /** The transcript region the running command's output opened in. */
    private volatile ShellTranscript.Segment segment;

    /**
     * Whether a command is running, and whether it has been asked to stop: what decides if a newly
     * typed line may start.
     *
     * @param processing         whether a command thread is still running
     * @param interruptRequested whether that command has already been asked to stop
     */
    record Busy(boolean processing, boolean interruptRequested) {
    }

    /**
     * What waits while a command runs: the request it has put to the model, the workers it
     * started, and the lines the person sent behind it.
     *
     * @param requests what the model's requests measured, the one in flight among them
     * @param queued   the lines sent while the command runs
     * @param workers  the session's workers, the run in flight among them
     */
    record Pending(RequestMetricsRecorder requests, QueuedMessages queued, WorkerRegistry workers) {
    }

    /**
     * @param glyphs     the marks this terminal can draw
     * @param transcript where the running command's sections are read from
     * @param prompt     a running command's question, while one is waiting for the answer
     * @param pending    the request in flight and the lines queued behind it, which the status
     *                   line shows
     */
    ShellActivity(Glyphs glyphs, ShellTranscript transcript, PromptHandshake prompt,
                  Pending pending) {
        this.glyphs     = glyphs;
        this.transcript = transcript;
        this.prompt     = prompt;
        this.pending    = pending;
    }

    /** @return whether a command is running */
    boolean isProcessing() {
        return processing;
    }

    /** @return whether the running command has been asked to stop */
    boolean isInterruptRequested() {
        return interruptRequested;
    }

    /** @return whether a command is running, and whether it is stopping */
    Busy busy() {
        return new Busy(processing, interruptRequested);
    }

    /** @return which phase the spinner is on */
    int spinnerFrame() {
        return spinnerFrame;
    }

    /** @return the transcript region the running command's output belongs to, or {@code null} */
    ShellTranscript.Segment segment() {
        return segment;
    }

    /**
     * Records which transcript region the next command's output belongs to.
     *
     * @param opened the region, or {@code null} when the console has been emptied
     */
    void setSegment(ShellTranscript.Segment opened) {
        segment = opened;
    }

    /**
     * Marks a command as running, with nothing asked of it yet.
     *
     * @param opening what the header says until the command prints a sub-header of its own
     */
    void begin(String opening) {
        initialActivity    = opening;
        processing         = true;
        interruptRequested = false;
        spinnerFrame       = 0;
        InterruptSignal.clear();
    }

    /**
     * Marks the running command as finished.
     *
     * <p>{@code processing} is cleared last: the tick starts the next queued line as soon as it
     * reads false, and that start sets the fields above for the new command.</p>
     */
    void end() {
        initialActivity = "";
        processing      = false;
    }

    /**
     * Asks the running command to stop, if one is running.
     *
     * @return whether there was a command to ask
     */
    boolean requestInterrupt() {
        if (!processing) {
            return false;
        }
        interruptRequested = true;
        InterruptSignal.request();
        return true;
    }

    /**
     * Turns the spinner one phase, while a command runs.
     *
     * @return whether a command is running, and so the screen needs drawing again to show both the
     *         spinner and the output it has streamed
     */
    boolean tick() {
        if (!processing) {
            return false;
        }
        spinnerFrame++;
        return true;
    }

    /**
     * What the shell is doing right now: the command, how long it has been running, what the
     * request has cost so far, and how many lines wait their turn.
     *
     * <p>Assembled in one place and shown in one place. The spinner animated in both the console
     * heading and the status bar at once, and the command being run was named in the status bar as
     * well -- three renderings of "busy" for one request, while the command itself was already
     * visible in the transcript directly above.</p>
     *
     * <p>A spinner while the shell is waiting on a HUMAN would be a lie about who is holding things
     * up, so a waiting question gets a static mark instead.</p>
     *
     * @param width the columns the line may use
     * @return the status text
     */
    String liveStatus(int width) {
        String mark = prompt.isActive() ? "?" : glyphs.spinner(spinnerFrame);
        return ShellActivityLine.compose(new ShellActivityLine.Parts(mark, activity(), timing()),
                                         width, glyphs.bullet(), glyphs.ellipsis());
    }

    /**
     * What is being done.
     *
     * <p>Workers collect their own output, so the transcript reports nothing until each finishes.
     * Their progress replaces the section title for as long as they run; otherwise the bar would
     * hold the launch line unchanged for minutes, which reads exactly like a hang.</p>
     */
    private String activity() {
        String activity = pending.workers().progress()
                .orElseGet(() -> transcript.activeSectionTitleFor(segment));
        return activity.isEmpty() ? initialActivity : activity;
    }

    /**
     * What the request has cost so far, and the lines sent while the command runs, so a line that
     * was queued is seen to be waiting.
     */
    private String timing() {
        String timing = pending.requests()
                .inFlightStatus()
                .map(RequestMetricsRecorder.InFlightStatus::render)
                .orElse("");
        int waiting = pending.queued().size();
        if (waiting <= 0) {
            return timing;
        }
        String queued = waiting + " queued";
        return timing.isEmpty() ? queued : timing + "  " + glyphs.bullet() + "  " + queued;
    }
}
