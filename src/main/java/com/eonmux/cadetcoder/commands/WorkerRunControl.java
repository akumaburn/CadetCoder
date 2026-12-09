package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.agents.WorkerRegistry;
import com.eonmux.cadetcoder.agents.WorkerResult;
import com.eonmux.cadetcoder.agents.WorkerRun;
import com.eonmux.cadetcoder.agents.WorkerTask;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.util.List;
import java.util.Optional;

/**
 * The {@code workers} verbs that act on a run already started rather than start one: how far it
 * is, waiting for it, stopping it, and reading back what its workers printed.
 *
 * <p>Immutable. Every verb reads the run from the session's {@link WorkerRegistry}, which is
 * thread-safe.</p>
 */
final class WorkerRunControl {

    /** The command's usage, offered when there is nothing to list yet. */
    private final String         usage;
    /** The session's most recent workers run. */
    private final WorkerRegistry workers;

    /**
     * @param usage   the {@code workers} usage, as the command renders it
     * @param workers the session's most recent workers run, which every verb reads
     */
    WorkerRunControl(String usage, WorkerRegistry workers) {
        this.usage   = usage;
        this.workers = workers;
    }

    /**
     * Reports what the workers are doing right now, without waiting for them.
     *
     * @return the exit code
     */
    int status() {
        Optional<WorkerRun> running = workers.active();
        if (running.isEmpty()) {
            List<WorkerResult> last = workers.lastRun();
            OutputFormatter.printInfo(last.isEmpty()
                    ? "No workers are running and none have run yet."
                    : "No workers are running. The last run finished; `workers list` shows it.");
            return 0;
        }
        WorkerRun run = running.get();
        OutputFormatter.printSubheader("Workers");
        OutputFormatter.printInfo(run.finishedCount() + " of " + run.total() + " finished after "
                                  + WorkerResultReport.seconds(run.elapsedMillis()) + ".");
        for (WorkerTask task : run.tasks()) {
            String state = run.resultFor(task.index())
                    .map(r -> WorkerResultReport.mark(r).trim())
                    .orElse("running");
            OutputFormatter.printInfo(String.format("  %-8s %-10s %s",
                                                    state, task.name(), task.label()));
        }
        OutputFormatter.printInfo("`workers wait` blocks until they finish; `workers stop` ends them.");
        return 0;
    }

    /**
     * Blocks until the active run finishes, or until the given number of seconds has passed.
     *
     * @param args the command's arguments; the second, when given, is the number of seconds
     * @return the exit code
     */
    int waitFor(String[] args) {
        Optional<WorkerRun> running = workers.active();
        if (running.isEmpty()) {
            OutputFormatter.printInfo("No workers are running.");
            return 0;
        }
        long timeoutMillis = 0;
        if (args.length >= 2) {
            try {
                timeoutMillis = Math.max(0, Long.parseLong(args[1].trim())) * 1000L;
            } catch (NumberFormatException e) {
                OutputFormatter.printError("Not a number of seconds: " + args[1]);
                return 1;
            }
        }
        WorkerRun run = running.get();
        if (!run.await(timeoutMillis)) {
            OutputFormatter.printWarning("Still running: " + run.finishedCount() + " of "
                                         + run.total() + " finished. `workers wait` again, or"
                                         + " `workers stop`.");
            return 1;
        }
        return WorkerResultReport.printSummary(run.results(), run.total(), run.elapsedMillis());
    }

    /**
     * Ends the active run, keeping what finished.
     *
     * @return the exit code
     */
    int stop() {
        Optional<WorkerRun> running = workers.active();
        if (running.isEmpty()) {
            OutputFormatter.printInfo("No workers are running.");
            return 0;
        }
        WorkerRun run = running.get();
        int stopped = run.cancel();

        // What finished is kept: a stopped run's partial results are usually why it was stopped.
        OutputFormatter.printWarning("Stopped " + stopped + " worker" + (stopped == 1 ? "" : "s")
                                     + ". " + run.finishedCount() + " of " + run.total()
                                     + " had finished; their output is still available"
                                     + " with `workers show <n>`.");
        return 0;
    }

    /**
     * Lists the most recent run without re-running anything.
     *
     * @return the exit code
     */
    int list() {
        boolean            running = workers.active().isPresent();
        List<WorkerResult> run     = workers.lastRun();
        if (run.isEmpty()) {
            // A run in flight that has not yet had a worker report is not "nothing has run": telling
            // the model to start some would have it refused for overlapping with the run it was just
            // told did not exist.
            OutputFormatter.printInfo(running
                    ? "Workers are running and none have reported yet. `workers status` shows how far"
                      + " along they are."
                    : "No workers have run yet. Start some with: " + usage);
            return 0;
        }
        OutputFormatter.printHeader(running ? "Workers (run in progress)" : "Workers (last run)");
        for (WorkerResult result : run) {
            OutputFormatter.printInfo(String.format("  %s %-10s %6.1fs  %s",
                                                    WorkerResultReport.mark(result),
                                                    result.task().name(),
                                                    result.durationMillis() / 1000.0,
                                                    result.task().label()));
        }
        return 0;
    }

    /**
     * Reprints one worker's output in full.
     *
     * @param args the command's arguments; the second is the worker's number
     * @return the exit code
     */
    int show(String[] args) {
        if (args.length < 2) {
            OutputFormatter.printError("Which worker? e.g. workers show 2");
            return 1;
        }
        int index;
        try {
            index = Integer.parseInt(args[1].trim());
        } catch (NumberFormatException e) {
            OutputFormatter.printError("Not a worker number: " + args[1]);
            return 1;
        }
        Optional<WorkerResult> found = workers.worker(index);
        if (found.isEmpty()) {
            OutputFormatter.printError("No worker " + index + " in the last run.");
            return 1;
        }
        WorkerResultReport.printWorker(found.get());
        return 0;
    }
}
