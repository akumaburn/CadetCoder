package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.jobs.BackgroundJob;
import com.eonmux.cadetcoder.jobs.JobRegistry;
import com.eonmux.cadetcoder.timers.TimerInterval;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.util.Optional;

/**
 * What {@code job output} shows of what a job has printed.
 *
 * <p>What is NEW by default, because that is the question asked repeatedly: an agent checking on a
 * build wants what has happened since it last looked, and being handed the whole transcript each
 * time would spend the context window on lines it has already read. {@code --all} is there for the
 * first look at a job that has already finished.</p>
 */
final class JobOutputView {

    /** How many lines {@code job output} shows when nobody says. */
    private static final int DEFAULT_OUTPUT_LINES = 200;

    private JobOutputView() {
    }

    /**
     * What one {@code job output} asked for.
     *
     * @param id    the job, or {@code null} when none was named
     * @param lines how many new lines at most; zero or less for all of them
     * @param all   whether to read from the start rather than from where the last read stopped
     * @param error what is wrong with the arguments, or {@code null} when they could be read
     */
    record Request(String id, int lines, boolean all, String error) {

        /**
         * Reads the arguments of one {@code job output}.
         *
         * @param args the job id, then any options
         * @return what was asked for, or a request whose {@link #error()} says why it cannot be read
         */
        static Request read(String[] args) {
            String  id    = null;
            int     lines = DEFAULT_OUTPUT_LINES;
            boolean all   = false;
            for (int i = 0; i < args.length; i++) {
                String token = args[i];
                if ("--all".equals(token) || "-a".equals(token)) {
                    all = true;
                } else if ("--lines".equals(token) || "-n".equals(token)) {
                    if (i + 1 >= args.length) {
                        return unreadable("Missing value for " + token + ".");
                    }
                    try {
                        // Zero or less means every line there is, which is what JobOutput's own limit
                        // means. Clamped to one, `--all` could not show more than a screenful.
                        lines = Integer.parseInt(args[++i].trim());
                    } catch (NumberFormatException notANumber) {
                        return unreadable("Not a number of lines: " + args[i]);
                    }
                } else if (id == null) {
                    id = token;
                }
            }
            return new Request(id, lines, all, null);
        }

        private static Request unreadable(String error) {
            return new Request(null, DEFAULT_OUTPUT_LINES, false, error);
        }
    }

    /**
     * Shows what a job has printed, and moves its read position past it.
     *
     * @param jobs the session's jobs, among which the one asked for is found
     * @param args the job id, then any options
     * @return the exit code
     */
    static int show(JobRegistry jobs, String[] args) {
        Request asked = Request.read(args);
        if (asked.error() != null) {
            OutputFormatter.printError(asked.error());
            return 1;
        }
        if (asked.id() == null) {
            OutputFormatter.printError("Which job? `job output <id>`. `job list` shows them.");
            return 1;
        }
        Optional<BackgroundJob> found = jobs.find(asked.id());
        if (found.isEmpty()) {
            OutputFormatter.printError("No job called " + asked.id().trim() + ". `job list` shows them.");
            return 1;
        }
        showNew(found.get(), asked);
        return 0;
    }

    /** Reads what the request asked for off the job, and shows it with any gaps in it. */
    private static void showNew(BackgroundJob job, Request asked) {
        int lines = asked.lines();
        if (asked.all()) {
            job.rewind();
            // `--all` means all of it. Left at the default, it would rewind to the start and then
            // show the same last two hundred lines, having consumed everything before them.
            lines = 0;
        }
        long                missed = job.missed();
        BackgroundJob.Slice slice  = job.readNew(lines);

        OutputFormatter.printSubheader(job.id() + " (" + JobOutcome.of(job) + ") " + job.command());
        warnOfGaps(missed, slice);
        if (slice.lines().isEmpty()) {
            // The run time is in the sentence for the reason it is in a wait that runs out: without
            // it, asking twice gives the same answer twice, and that is refused as a loop.
            OutputFormatter.printInfo(job.isDone()
                    ? "Nothing new. The job has finished."
                    : "Nothing new since you last looked. It is still running, "
                      + TimerInterval.render(job.runtime()) + " so far.");
            return;
        }
        OutputFormatter.printOutputBlock(String.join(System.lineSeparator(), slice.lines()));
    }

    /** Says which lines the reader will never see: dropped by the job, or passed by this read. */
    private static void warnOfGaps(long missed, BackgroundJob.Slice slice) {
        if (missed > 0) {
            OutputFormatter.printWarning(
                    missed + (missed == 1 ? " line was" : " lines were")
                    + " dropped before this: the job has printed more than is kept.");
        }
        if (slice.skipped() > 0) {
            OutputFormatter.printWarning(
                    slice.skipped() + (slice.skipped() == 1 ? " earlier line is" : " earlier lines are")
                    + " not shown, and this read has passed them: ask with `-n 0` next time to see"
                    + " everything a job has printed.");
        }
    }
}
