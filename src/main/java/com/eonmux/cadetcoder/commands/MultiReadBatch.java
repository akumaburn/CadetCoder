package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.security.SecurityValidator;
import com.eonmux.cadetcoder.ui.CapturedRun;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.ProgramOutput;
import com.eonmux.cadetcoder.util.FailureReason;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * One {@code multiread} batch: every file read in turn within the budgets, then a summary that
 * names each file that was not read and why.
 *
 * <p>Not thread-safe. One instance reads one batch, and counts what it read as it goes.</p>
 */
final class MultiReadBatch {

    private final MultiReadOptions options;
    private final GlobExpansion    expansion;
    private final BooleanSupplier  stopAsked;
    private final ReadCommand      reader;
    private final List<String>     files;
    private final List<String>     overflow;
    private final List<String>     notRead = new ArrayList<>();

    private int     succeeded;
    private int     failed;
    private int     linesRemaining;
    private boolean stoppedByUser;

    /**
     * @param options   the budgets
     * @param expansion the files to read, and the globs that matched none
     * @param stopAsked whether the person has asked the command to stop
     * @param reader    reads each file, put to the file rules it holds
     */
    MultiReadBatch(MultiReadOptions options, GlobExpansion expansion, BooleanSupplier stopAsked,
                   ReadCommand reader) {
        List<String> resolved = expansion.resolved();
        boolean      tooMany  = resolved.size() > options.maxFiles();
        this.options        = options;
        this.expansion      = expansion;
        this.stopAsked      = stopAsked;
        this.reader         = reader;
        this.files          = tooMany ? resolved.subList(0, options.maxFiles()) : resolved;
        this.overflow       = tooMany ? resolved.subList(options.maxFiles(), resolved.size()) : List.of();
        this.linesRemaining = options.maxTotalLines();
    }

    /**
     * Reads every file, honouring the budgets, and reports everything that was skipped.
     *
     * @return {@code 0} when at least one file was read, {@code 1} when none could be
     */
    int read() {
        OutputFormatter.printHeader("Reading " + files.size()
                + (files.size() == 1 ? " file" : " files"));
        readEach();
        printSummary();
        if (succeeded == 0) {
            OutputFormatter.printError("multiread: no files could be read");
            return 1;
        }
        return 0;
    }

    private void readEach() {
        for (int i = 0; i < files.size(); i++) {
            // Which of the two stopped the batch is recorded HERE, where it is known. Re-derived at
            // print time from a single template, a batch the user stopped would report
            // "--max-total-lines exhausted" with most of that budget still unspent, and advise
            // raising a limit that was never the constraint.
            if (stopAsked.getAsBoolean()) {
                notRead.addAll(files.subList(i, files.size()));
                stoppedByUser = true;
                OutputFormatter.printWarning("Interrupted; stopped before reading the remaining files.");
                return;
            }
            if (linesRemaining <= 0) {
                notRead.addAll(withoutRefused(files.subList(i, files.size())));
                return;
            }
            String file = files.get(i);
            OutputFormatter.printSubheader("[" + (i + 1) + "/" + files.size() + "] " + file);
            Capture capture = readOne(file, Math.min(options.limit(), linesRemaining), options.offset());
            if (capture.exitCode() == 0) {
                succeeded++;
            } else {
                failed++;
            }
            linesRemaining -= capture.lineCount();
        }
    }

    /** What one delegated read produced. */
    private record Capture(int exitCode, int lineCount) {
    }

    /**
     * The files a larger budget would read: a file the access rules refuse is reported as refused,
     * so it is not offered as one to read next.
     */
    private List<String> withoutRefused(List<String> files) {
        SecurityValidator validator = reader.rules();
        List<String> readable = new ArrayList<>();
        for (String file : files) {
            String whyRefused = validator.whyReadIsRefused(file);
            if (whyRefused == null) {
                readable.add(file);
            } else {
                OutputFormatter.printWarning("Not read - " + file + ": " + whyRefused + ".");
            }
        }
        return readable;
    }

    /**
     * Reads one file through {@link ReadCommand}, echoing its output and counting the lines it
     * produced so the batch-wide line budget can be enforced exactly.
     *
     * <p>{@code read} parses each call into a fresh instance of itself, so a batch can never be
     * affected by option state left behind by an earlier file or an earlier command.</p>
     */
    private Capture readOne(String file, int limit, int offset) {
        // Captured per THREAD rather than by swapping System.out: multiread is reachable from the
        // agent loop, which WorkerPool runs on several threads at once, and a global swap there
        // leaves the process printing into a discarded buffer (see CapturedRun).
        CapturedRun.Result run = CapturedRun.of(() -> readReportingFailure(file, limit, offset));

        // Re-emitted after the capture ends, so it goes wherever this thread's output belongs. The
        // capture held no markers, so the file's lines are marked here.
        ProgramOutput.print(run.output());
        return new Capture(run.exitCode(), countLines(run.output()));
    }

    /**
     * Reads one file of the batch, which costs only that file when it fails.
     *
     * <p>A file that cannot be read is reported by {@code read} itself. Anything else that stops
     * the read is logged and reported in the file's place, and the batch goes on to the next
     * file.</p>
     */
    private int readReportingFailure(String file, int limit, int offset) {
        try {
            return reader.execute(new String[] {
                    file, "--limit", String.valueOf(limit), "--offset", String.valueOf(offset)});
        } catch (RuntimeException e) {
            DebugLogger.getInstance().error("MultiReadBatch", "Failed to read " + file, e);
            OutputFormatter.printError("Failed to read " + file + ": " + FailureReason.of(e));
            return 1;
        }
    }

    /** Counts emitted lines, which is what the batch-wide budget is spent on. */
    private static int countLines(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int lines = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                lines++;
            }
        }
        return text.endsWith("\n") ? lines : lines + 1;
    }

    /**
     * Reports the outcome, naming every file that was NOT read and why.
     *
     * <p>Stated explicitly rather than left implicit: a batch reader that quietly returns fewer files
     * than asked for reads as "that is all there is", which is exactly the wrong conclusion for a
     * model to draw.</p>
     */
    private void printSummary() {
        OutputFormatter.printHeader("multiread summary");
        OutputFormatter.printInfo("Read " + succeeded + (succeeded == 1 ? " file" : " files")
                + (failed > 0 ? ", " + failed + " could not be read" : "")
                + "; " + (options.maxTotalLines() - Math.max(linesRemaining, 0)) + " lines emitted.");

        if (!expansion.unmatched().isEmpty()) {
            OutputFormatter.printWarning("No files matched: " + String.join(" ", expansion.unmatched()));
        }
        if (!overflow.isEmpty()) {
            OutputFormatter.printWarning("Not read - --max-files=" + options.maxFiles() + " reached ("
                    + overflow.size() + " more): " + String.join(" ", overflow));
            OutputFormatter.printInfo("Raise it with --max-files=<n>, or read the rest in another call.");
        }
        printNotRead();
    }

    /** Names the files the batch stopped before, and which of the two stopped it. */
    private void printNotRead() {
        if (notRead.isEmpty()) {
            return;
        }
        if (stoppedByUser) {
            OutputFormatter.printWarning("Not read - stopped (" + notRead.size() + " more): "
                    + String.join(" ", notRead));
            OutputFormatter.printInfo("Read the rest in another call.");
            return;
        }
        OutputFormatter.printWarning("Not read - --max-total-lines=" + options.maxTotalLines()
                + " exhausted (" + notRead.size() + " more): " + String.join(" ", notRead));
        OutputFormatter.printInfo(
                "Raise it with --max-total-lines=<n>, lower --limit=<n> per file, "
                + "or read the rest in another call.");
    }
}
