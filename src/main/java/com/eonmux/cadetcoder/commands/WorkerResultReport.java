package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.agents.WorkerResult;
import com.eonmux.cadetcoder.agents.WorkerTask;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.util.List;

/**
 * How the results of a workers run are printed: each worker as its own section, and the run as a
 * one-line-per-worker summary that also answers for the run's exit code.
 *
 * <p>Stateless. {@link #printWorker} is called from the pool's threads as each worker finishes, and
 * holds nothing between calls.</p>
 */
final class WorkerResultReport {

    private WorkerResultReport() {
    }

    /**
     * Prints one finished worker as its own section.
     *
     * <p>A sub-header, so the shell opens a navigable region for it: a worker's output is a whole
     * agentic run, and several of them concatenated into one flat stream would be unreadable.</p>
     *
     * @param result what the worker came to
     */
    static void printWorker(WorkerResult result) {
        WorkerTask task = result.task();
        OutputFormatter.printSubheader(task.name() + "  " + task.label());
        for (String line : result.output()) {
            // Verbatim: the worker's lines already carry their own markers, and re-marking them
            // here would stamp a second glyph onto every line of a nested run.
            OutputFormatter.println(line);
        }
        String timing = seconds(result.durationMillis());
        switch (result.status()) {
            case COMPLETED -> OutputFormatter.printSuccess(task.name() + " finished in " + timing);
            case INTERRUPTED -> OutputFormatter.printWarning(task.name() + " was stopped after " + timing);
            default -> OutputFormatter.printError(task.name() + " failed after " + timing
                                                  + (result.failure() == null ? ""
                                                                              : ": " + result.failure()));
        }
    }

    /**
     * Prints the run's summary and answers for it.
     *
     * <h2>Why the denominator is the run's total</h2>
     *
     * <p>{@code results} holds the workers that finished, so measuring success against its own size
     * asks whether the workers that finished, finished. A run stopped after two of four succeeded
     * satisfied {@code done == results.size()}, reported "2 of 2", and exited 0 -- overall success
     * for a run that lost half its workers.</p>
     *
     * @param results       what each finished worker came to
     * @param started       how many workers the run was given
     * @param elapsedMillis how long the run took
     * @return 0 when every worker that was started succeeded, 1 when any did not
     */
    static int printSummary(List<WorkerResult> results, int started, long elapsedMillis) {
        long done = results.stream().filter(WorkerResult::succeeded).count();

        OutputFormatter.printSubheader("Workers");
        OutputFormatter.printInfo(done + " of " + started + " succeeded in " + seconds(elapsedMillis)
                                  + ".  `workers show <n>` reprints one in full.");
        for (WorkerResult result : results) {
            OutputFormatter.printInfo("  " + mark(result) + " " + result.task().name()
                                      + "  " + result.task().label());
        }
        return done == started ? 0 : 1;
    }

    /**
     * Prints which workers of a resumed run are kept and which run again, then the kept ones in
     * full.
     *
     * @param resumed the resumed run
     * @param saved   how many workers the interrupted run had
     */
    static void printResumption(ResumedWorkers resumed, int saved) {
        OutputFormatter.printHeader("Resuming " + resumed.tasks().size() + " of " + saved
                                    + " workers");
        for (WorkerResult result : resumed.kept()) {
            OutputFormatter.printInfo("  kept     " + result.task().name() + "  "
                                      + result.task().label());
        }
        for (WorkerTask task : resumed.tasks()) {
            OutputFormatter.printInfo("  again    " + task.name() + "  " + task.label());
        }
        for (WorkerResult result : resumed.kept()) {
            printWorker(result);
        }
    }

    /**
     * @param result what a worker came to
     * @return how it ended, as a four-character column
     */
    static String mark(WorkerResult result) {
        return switch (result.status()) {
            case COMPLETED -> "ok  ";
            case INTERRUPTED -> "stop";
            default -> "fail";
        };
    }

    /** @return a duration in seconds, to one decimal place */
    static String seconds(long millis) {
        return String.format("%.1fs", millis / 1000.0);
    }
}
