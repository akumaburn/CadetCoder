package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.Glyphs;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.ProgramOutput;
import com.eonmux.cadetcoder.ui.UnifiedOutput;
import com.eonmux.cadetcoder.util.ExitCode;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

/**
 * What a search found, printed in the shape the run asked for and copied in full to the debug log,
 * and what the run as a whole came to.
 */
final class GrepReport {

    private static final Glyphs HEADER_GLYPHS = Glyphs.system();

    /** What separates two groups of lines that are not next to each other in the file. */
    private static final String GAP = "--";

    /** Where the copy of the results is filed in the debug log. */
    private static final String DEBUG_SECTION = "Search Results";

    private final GrepMatching          matching;
    private final GrepLineFormat        format;
    private final LoggingCommandSupport log;

    /**
     * What one report prints, in total.
     *
     * @param files   how many files matched
     * @param matches how many lines the pattern selected in them
     */
    private record Totals(int files, int matches) {
    }

    /**
     * @param matching what the run was looking for, which decides the shape of the output
     * @param format   how each result line is written
     * @param log      where the report also goes, in full, for the debug log
     */
    GrepReport(GrepMatching matching, GrepLineFormat format, LoggingCommandSupport log) {
        this.matching = matching;
        this.format   = format;
        this.log      = log;
    }

    /**
     * Says what a finished walk came to: its matches, or that there were none; then what it could
     * not look at; then whether it stopped before it had looked everywhere.
     *
     * @param search     the walk that has just run
     * @param results    what it found, by file
     * @param pattern    what was looked for
     * @param searchPath where it was looked for, for the debug log
     * @return the exit code the run ends with
     */
    int concluded(GrepSearch search, Map<Path, List<GrepMatch>> results, String pattern,
                  String searchPath) {
        // The lines each file contributed include the ones kept for what they surround, so the
        // figure comes from the one rule that separates the two.
        int totalMatches = GrepMatch.matchedIn(results.values());
        log.logDataProcessing("search", "total matches", totalMatches, 0);

        // What a search that did not finish found is not what is in the project: an empty map means
        // "stopped before the first match", not "there are none", and a non-empty one is a floor
        // rather than a count.
        if (results.isEmpty() && !search.wasCutShort()) {
            // Zero matches is a successful search, not an error, so the exit code stays 0.
            log.logWarning("No matches found", String.format("No matches found for pattern: %s", pattern));
            OutputFormatter.printWarning("No matches found for pattern: " + pattern);
        } else if (!results.isEmpty()) {
            log.logStep("Displaying results",
                        String.format("Files: %d, Matches: %d", results.size(), totalMatches));
            show(results, pattern, searchPath);
        }

        // What could not be read is reported exactly once, after the results, so a problem file
        // never displaces the matches themselves.
        search.omissions().report(log);
        return search.wasCutShort() ? stoppedEarly(totalMatches) : 0;
    }

    /** Says that the search was stopped before it had looked everywhere. */
    private static int stoppedEarly(int totalMatches) {
        OutputFormatter.printWarning(
                "Search stopped before it had looked everywhere; " + totalMatches
                + (totalMatches == 1 ? " match" : " matches")
                + " found so far. There may be more.");
        return ExitCode.INTERRUPTED;
    }

    /**
     * Prints the matches, in whichever of the three shapes this run asked for.
     *
     * @param results     what was found, by file
     * @param pattern     what was looked for, for the debug log
     * @param searchPath  where it was looked for, for the debug log
     */
    private void show(Map<Path, List<GrepMatch>> results, String pattern, String searchPath) {
        Path          currentDir = Paths.get(".").toAbsolutePath().normalize();
        StringBuilder captured   = new StringBuilder();

        for (Map.Entry<Path, List<GrepMatch>> entry : results.entrySet()) {
            Path relativePath = currentDir.relativize(entry.getKey().toAbsolutePath());
            if (matching.filesOnly()) {
                // Primary result: routed through a non-gated channel so file names are not
                // suppressed at MINIMAL verbosity (printInfo only emits at NORMAL+).
                println(relativePath.toString(), captured);
            } else if (matching.countOnly()) {
                println(String.format("%s:%d", relativePath, entry.getValue().size()), captured);
            } else {
                showFile(relativePath.toString(), entry.getValue(), captured);
            }
        }

        Totals totals  = new Totals(results.size(), GrepMatch.matchedIn(results.values()));
        String summary = String.format("Found %d match%s in %d file%s",
                                       totals.matches(), totals.matches() == 1 ? "" : "es",
                                       totals.files(), totals.files() == 1 ? "" : "s");
        OutputFormatter.printSuccess(summary);
        captured.append("SUMMARY: ").append(summary).append("\n");

        record(pattern, searchPath, totals, captured);
    }

    /** One file's header and its matching lines. */
    private void showFile(String header, List<GrepMatch> matches, StringBuilder captured) {
        OutputFormatter.printHeader(header);
        // The capture buffer (debug log only) mirrors the console rather than hand-building the
        // header shape, which had already drifted from what printHeader emits.
        captured.append(HEADER_GLYPHS.headerMarker()).append(' ').append(header)
                .append(HEADER_GLYPHS.headerCloser()).append('\n');

        int previousLine = 0;
        try (ProgramOutput.Block ignored = ProgramOutput.open()) {
            for (GrepMatch match : matches) {
                if (previousLine != 0 && match.lineNumber() > previousLine + 1) {
                    UnifiedOutput.println(GAP);
                    captured.append(GAP).append("\n");
                }
                previousLine = match.lineNumber();

                String rendered = format.rendered(match);
                UnifiedOutput.println(rendered);
                captured.append(rendered).append("\n");
            }
        }
        UnifiedOutput.println();
        captured.append("\n");
    }

    /** Prints one primary result line and keeps a copy for the debug log. */
    private static void println(String line, StringBuilder captured) {
        OutputFormatter.println(line);
        captured.append(line).append("\n");
    }

    /** The whole of what was shown, for the debug log. */
    private void record(String pattern, String searchPath, Totals totals, StringBuilder captured) {
        log.logDebug(DEBUG_SECTION, String.format("PATTERN: %s", pattern));
        log.logDebug(DEBUG_SECTION, String.format("SEARCH_PATH: %s", searchPath));
        log.logDebug(DEBUG_SECTION, String.format("TOTAL_FILES: %d", totals.files()));
        log.logDebug(DEBUG_SECTION, String.format("TOTAL_MATCHES: %d", totals.matches()));
        log.logDebug(DEBUG_SECTION,
                     String.format("OPTIONS: count=%b, files_only=%b, line_numbers=%b, invert=%b",
                                   matching.countOnly(), matching.filesOnly(), format.lineNumbers(),
                                   matching.invertMatch()));
        log.logDebug(DEBUG_SECTION,
                     String.format("RESULTS_LENGTH: %d characters", captured.length()));
        log.logDebug(DEBUG_SECTION, "=== SEARCH RESULTS START ===");
        log.logDebug(DEBUG_SECTION, captured.toString());
        log.logDebug(DEBUG_SECTION, "=== SEARCH RESULTS END ===");
    }
}
