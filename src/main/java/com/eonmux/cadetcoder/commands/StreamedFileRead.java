package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.ProgramOutput;
import com.eonmux.cadetcoder.util.TextFiles;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * A range of a large file shown line by line, without holding the file in memory.
 *
 * <p>The file is read twice when it is small enough to count: once for its length, so the reader is
 * told how much was left out, and once to show the range. Every pass stops when the person asks the
 * command to stop.</p>
 *
 * <p>Not thread-safe. One instance shows one range, and counts lines as it goes.</p>
 */
final class StreamedFileRead {

    /** Above this, the whole file is not read just to say how long it is. */
    private static final long COUNTABLE_SIZE = 50L * 1024 * 1024;

    /** How many lines a counting or skipping pass reads between checks for a stop. */
    private static final int SCAN_CHECK_INTERVAL = 1000;

    /** How many shown lines pass between checks for a stop. */
    private static final int SHOW_CHECK_INTERVAL = 100;

    private static final String LOG_OPERATION = "File Read";

    private final LoggingCommandSupport               log;
    private final CommandRegistry.InterruptionContext interruption;
    private final Path                                path;

    private int  startLine;
    private int  endLine;
    private int  lineNumber = 1;
    private int  linesRead;
    private long totalLines;

    /**
     * @param log          where the steps and the shown content are recorded
     * @param interruption the command's interruption context; may be {@code null}
     * @param path         the file, already checked as readable text
     */
    StreamedFileRead(LoggingCommandSupport log, CommandRegistry.InterruptionContext interruption,
                     Path path) {
        this.log          = log;
        this.interruption = interruption;
        this.path         = path;
    }

    /**
     * Shows lines {@code first} to {@code last} of the file.
     *
     * @param first the first line to show, counting from one
     * @param last  the last line to show
     * @return the exit code: {@code 1} for a range past the end or a stop before anything was shown
     * @throws IOException if the file cannot be read
     */
    int show(int first, int last) throws IOException {
        this.startLine = first;
        this.endLine   = last;
        if (Files.size(path) < COUNTABLE_SIZE && !countAllLines()) {
            return 1;
        }
        NumberedListing listing = new NumberedListing(log);
        try (BufferedReader reader = shownAsText(path)) {
            if (!skipToStart(reader)) {
                return 1;
            }
            if (!showRange(reader, listing)) {
                return 0;
            }
            countTheRest(reader);
            if (linesRead == 0) {
                return reportNothingShown();
            }
            reportShownRange();
        }
        logRead(listing);
        return 0;
    }

    /**
     * Opens a file the way everything else in the tool opens one.
     *
     * <p>UTF-8, with a byte that is not valid UTF-8 shown as U+FFFD rather than ending the read.
     * A strict reader here turned one mis-encoded byte into a failure for the whole file, so a
     * Latin-1 source file that {@code grep} searches and the index stores could not be looked
     * at by the one command whose job is to show it. The replacement characters are in the output,
     * where the reader can see them.</p>
     *
     * @param path the file to read
     * @return a reader over its text
     * @throws IOException if the file cannot be opened
     */
    private static BufferedReader shownAsText(Path path) throws IOException {
        return new BufferedReader(new InputStreamReader(Files.newInputStream(path),
                                                        TextFiles.lossyUtf8Decoder()));
    }

    /** Whether the person has asked the command to stop. */
    private boolean stopWasAsked() {
        return interruption != null && interruption.isInterrupted();
    }

    /** Counts every line of the file; {@code false} when the person stopped it first. */
    private boolean countAllLines() throws IOException {
        try (BufferedReader counter = shownAsText(path)) {
            while (counter.readLine() != null) {
                totalLines++;
                if (totalLines % SCAN_CHECK_INTERVAL == 0 && stopWasAsked()) {
                    log.logStep("Line counting", "Interrupted by user");
                    OutputFormatter.printWarning("Operation interrupted by user");
                    return false;
                }
            }
        }
        return true;
    }

    /** Reads past the lines before the range; {@code false} when the person stopped it first. */
    private boolean skipToStart(BufferedReader reader) throws IOException {
        while (lineNumber < startLine && reader.readLine() != null) {
            lineNumber++;
            if (lineNumber % SCAN_CHECK_INTERVAL == 0 && stopWasAsked()) {
                log.logStep("Line skipping", "Interrupted by user");
                OutputFormatter.printWarning("Operation interrupted by user");
                return false;
            }
        }
        return true;
    }

    /** Shows the range; {@code false} when the person stopped it part of the way through. */
    private boolean showRange(BufferedReader reader, NumberedListing listing) throws IOException {
        try (ProgramOutput.Block block = ProgramOutput.open()) {
            String line;
            while (lineNumber <= endLine && (line = reader.readLine()) != null) {
                if (linesRead > 0 && linesRead % SHOW_CHECK_INTERVAL == 0 && stopWasAsked()) {
                    // The lines already shown are the file's; the notice after them is not.
                    block.close();
                    log.logStep("Line reading", "Interrupted by user after reading " + linesRead + " lines");
                    OutputFormatter.printWarning("Operation interrupted by user after reading "
                                                 + linesRead + " lines");
                    return false;
                }
                listing.print(lineNumber, line);
                lineNumber++;
                linesRead++;
            }
            return true;
        }
    }

    /** Finishes the count when the first pass was skipped and the range ran to the end. */
    private void countTheRest(BufferedReader reader) throws IOException {
        if (totalLines != 0 || lineNumber > endLine) {
            return;
        }
        totalLines = lineNumber - 1;
        long countedLines = 0;
        while (reader.readLine() != null) {
            totalLines++;
            countedLines++;
            if (countedLines % SCAN_CHECK_INTERVAL == 0 && stopWasAsked()) {
                log.logStep("Line counting", "Interrupted by user after counting " + countedLines
                                             + " additional lines");
                return;
            }
        }
    }

    /**
     * Reports a range that showed nothing: an empty file, or a start past the end.
     *
     * <p>Asked of what was shown rather than of the skip counter. That counter stops for two
     * different reasons -- it reached the requested offset, or the file ran out -- and the two
     * coincide EXACTLY at the first line past the end, so a test of the counter let an offset one
     * past the end print a header, no content, and report success.</p>
     */
    private int reportNothingShown() throws IOException {
        log.logDebug(LOG_OPERATION, String.format("FILE: %s", path.toString()));
        log.logDebug(LOG_OPERATION, String.format("SIZE: %d bytes (large file mode)", Files.size(path)));
        if (lineNumber == 1) {
            log.logDebug(LOG_OPERATION, "LINES: 0");
            log.logDebug(LOG_OPERATION, "CONTENT: <empty file>");
            OutputFormatter.printWarning("File is empty");
            return 0;
        }
        log.logDebug(LOG_OPERATION, String.format("REQUESTED_LINE: %d", startLine));
        log.logDebug(LOG_OPERATION, String.format("ACTUAL_LINES: %d", lineNumber - 1));
        log.logDebug(LOG_OPERATION, "CONTENT: <requested line beyond file end>");
        OutputFormatter.printError("Requested offset " + startLine
                                   + " is beyond end of file (" + (lineNumber - 1)
                                   + " lines). Nothing to display.");
        return 1;
    }

    /** Says which lines were shown, and of how many when that is known. */
    private void reportShownRange() {
        if (totalLines > 0 && endLine < totalLines) {
            OutputFormatter.printInfo("Showing lines " + startLine + "-" + (startLine + linesRead - 1)
                                      + " of " + totalLines);
        } else if (totalLines == 0) {
            OutputFormatter.printInfo("Showed " + linesRead + " lines starting from line " + startLine);
        }
    }

    /** Records the read in the debug log. */
    private void logRead(NumberedListing listing) throws IOException {
        log.logDebug(LOG_OPERATION, String.format("FILE: %s", path.toString()));
        log.logDebug(LOG_OPERATION, String.format("SIZE: %d bytes (large file mode)", Files.size(path)));
        log.logDebug(LOG_OPERATION, String.format("TOTAL_LINES: %d", totalLines > 0 ? totalLines : linesRead));
        log.logDebug(LOG_OPERATION, String.format("DISPLAYED_LINES: %d-%d", startLine,
                                                  startLine + linesRead - 1));
        listing.logShownContent();
    }
}
