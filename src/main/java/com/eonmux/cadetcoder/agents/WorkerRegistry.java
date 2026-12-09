package com.eonmux.cadetcoder.agents;

import java.util.List;
import java.util.Optional;

/**
 * The most recent worker run, kept so it can be inspected after it has scrolled away.
 *
 * <h2>Why only the most recent</h2>
 *
 * <p>A worker's output is the full transcript of an agentic run and can be thousands of lines, so
 * keeping every run for the life of the process would grow without bound in exchange for a history
 * nobody asked for. The last run is what "show me what worker 2 found" means in practice; anything
 * older is already in the console scrollback and in the session log.</p>
 *
 * <h2>Why the run itself, and not a copy of its results</h2>
 *
 * <p>A separate list of results, published when a command finished waiting on the run, would be a
 * second record of one run, and the two can disagree. A run left to finish in the background would
 * publish nothing, so {@code workers show} would answer from the run before it. A copied list is
 * addressed by position, so after a run where worker 2 was stopped and worker 3 finished, asking for
 * worker 2 would print worker 3's output.</p>
 *
 * <p>Holding the run and deriving everything from it avoids both: there is nothing to publish and
 * nothing to fall behind, and a worker is addressed by its own number.</p>
 *
 * <h2>Who owns it</h2>
 *
 * <p>The program builds one for the process and hands it to the {@code workers} command, which
 * starts runs, and to everything that asks after them: the shell's panes, {@code resume}, and the
 * wait a one-shot invocation makes before it exits.</p>
 *
 * <p>Thread-safe: the one reference is volatile, and the run it names is itself thread-safe.</p>
 */
public final class WorkerRegistry {

    private volatile WorkerRun current;

    /**
     * The run currently in flight, if any.
     *
     * <p>One at a time, deliberately. Several concurrent runs would multiply into more agents than
     * the provider will answer, and — worse — would make "the workers" ambiguous in every question
     * asked about them afterwards. A second start is refused with a message saying how to wait for
     * or stop the first, which is a better answer than silently queueing behind it.</p>
     *
     * @return the active run, or empty when nothing is running
     */
    public Optional<WorkerRun> active() {
        WorkerRun run = current;
        if (run == null || run.isDone()) {
            return Optional.empty();
        }
        return Optional.of(run);
    }

    /**
     * How far along the run in flight is, for the shell's live status line.
     *
     * <h2>Why the shell needs telling at all</h2>
     *
     * <p>Every other activity reports itself by printing: the header bar reads the transcript's
     * active section, so whatever a command last said IS the status. Workers deliberately break
     * that, because their output is collected per worker rather than streamed -- which is what
     * keeps concurrent runs attributable, but also means the transcript says nothing for as long as
     * they run.</p>
     *
     * <p>Without this the header would sit on the launch line, unchanged, for minutes: the one
     * shape of status that is indistinguishable from a hang. A count of finished workers is small,
     * but it is the difference between "working" and "stuck". It is read from the run itself, so
     * it ends however the run ends: finished, failed, or cancelled before it was ever
     * scheduled.</p>
     *
     * @return a short progress phrase such as {@code 2/5 workers done}, or empty when none are
     *         running
     */
    public Optional<String> progress() {
        return active().map(run -> run.finishedCount() + "/" + run.total() + " workers done");
    }

    /** @return the most recent run, whether or not it has finished */
    public Optional<WorkerRun> mostRecent() {
        return Optional.ofNullable(current);
    }

    /** Registers a newly started run, replacing whatever came before. */
    public void setActive(WorkerRun run) {
        current = run;
    }

    /**
     * The results of the most recent run, as far as it has got.
     *
     * @return the finished results in worker order, empty when nothing has run yet
     */
    public List<WorkerResult> lastRun() {
        WorkerRun run = current;
        return run == null ? List.of() : run.results();
    }

    /**
     * @param index 1-based worker number as shown in the transcript
     * @return that worker's result, when it has one
     */
    public Optional<WorkerResult> worker(int index) {
        WorkerRun run = current;
        return run == null ? Optional.empty() : run.resultFor(index);
    }

    /**
     * The worker numbers of the most recent run, in the order they were launched.
     *
     * <p>Numbers rather than positions: a run reports its workers by the number printed beside them,
     * and a list indexed by position says something different the moment one of them is missing.</p>
     *
     * @return the numbers, empty when nothing has run yet
     */
    public List<Integer> numbers() {
        WorkerRun run = current;
        return run == null ? List.of() : run.tasks().stream().map(WorkerTask::index).toList();
    }
}
