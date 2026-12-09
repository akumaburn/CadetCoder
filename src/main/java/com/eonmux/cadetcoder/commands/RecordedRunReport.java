package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.harness.ledger.LedgerException;
import com.eonmux.cadetcoder.harness.ledger.LedgerStats;
import com.eonmux.cadetcoder.harness.model.ModelRecord;
import com.eonmux.cadetcoder.harness.model.ModelStoreException;
import com.eonmux.cadetcoder.harness.run.RecordedRun;
import com.eonmux.cadetcoder.harness.run.RunSummary;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.util.List;
import java.util.Optional;

/**
 * One recorded agent run, printed in full: what it was asked for, what it came to, what it
 * established, and what it wrote down for itself.
 *
 * <p>Stateless and thread-safe.</p>
 */
final class RecordedRunReport {

    /** How much of a run's notes is printed before the reader is sent to the file. */
    static final int NOTES_LINES = 40;

    private RecordedRunReport() {
    }

    /**
     * Prints the run in full.
     *
     * <p>A part of the record that cannot be read is reported in its place, and the rest is still
     * printed, so a damaged ledger does not hide what the run was asked to do.</p>
     *
     * @param run the run
     * @return whether every part of the record could be read
     */
    static boolean printInFull(RecordedRun run) {
        OutputFormatter.printHeader("Run " + run.name());
        boolean whole = showSummary(run);
        whole &= showEvidence(run);
        whole &= showModels(run);
        showNotes(run);
        OutputFormatter.printInfo("  record: " + run.record().directory());
        return whole;
    }

    /** @return whether the run's summary could be read */
    private static boolean showSummary(RecordedRun run) {
        Optional<RunSummary> summary = run.summary();
        if (summary.isPresent()) {
            printIndented(summary.get().render());
            return true;
        }
        OutputFormatter.printWarning("  " + run.problem()
                                               .orElse("this record says nothing about itself"));
        return false;
    }

    /**
     * What really happened, in the few numbers it comes to.
     *
     * <p>Reported rather than thrown, so that a run whose ledger was damaged still shows what it was
     * asked to do and where the rest of its record is. The failure is what the exit code is for.</p>
     *
     * @return whether it could be read
     */
    private static boolean showEvidence(RecordedRun run) {
        try {
            Optional<LedgerStats> evidence = run.evidence();
            OutputFormatter.printInfo("  " + evidence.map(LedgerStats::render)
                                                     .orElse("ledger: nothing was recorded"));
            return true;
        } catch (LedgerException failure) {
            OutputFormatter.printError("  " + failure.getMessage());
            return false;
        }
    }

    /** @return whether the models this run wrote could be read */
    private static boolean showModels(RecordedRun run) {
        try {
            List<ModelRecord> models = run.models();
            if (models.isEmpty()) {
                OutputFormatter.printInfo("  models: none were written");
                return true;
            }
            OutputFormatter.printInfo("  models: " + models.size()
                                      + (models.size() == 1 ? " version" : " versions"));
            for (ModelRecord model : models) {
                OutputFormatter.printInfo("    " + model.render());
            }
            return true;
        } catch (ModelStoreException failure) {
            OutputFormatter.printError("  " + failure.getMessage());
            return false;
        }
    }

    /** What the agent wrote down for itself, up to the point where a terminal stops being useful. */
    private static void showNotes(RecordedRun run) {
        Optional<String> notes = run.notes();
        if (notes.isEmpty() || notes.get().isBlank()) {
            return;
        }
        String[] lines = notes.get().split("\n", -1);
        OutputFormatter.printSubheader("Notes");
        for (int at = 0; at < Math.min(lines.length, NOTES_LINES); at++) {
            OutputFormatter.println(lines[at]);
        }
        if (lines.length > NOTES_LINES) {
            OutputFormatter.printInfo("... " + (lines.length - NOTES_LINES) + " more lines in "
                                      + run.record().notes());
        }
    }

    private static void printIndented(String block) {
        for (String line : block.split("\n", -1)) {
            OutputFormatter.printInfo("  " + line);
        }
    }
}
