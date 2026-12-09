package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.UnifiedOutput;

/**
 * The lines of a file as {@code read} prints them: numbered, cut short when very long, and kept so
 * the debug log can record what was shown.
 *
 * <p>Not thread-safe. One instance lists one read.</p>
 */
final class NumberedListing {

    /** A line longer than this is cut, so one minified line does not fill the reader's context. */
    private static final int MAX_LINE_LENGTH = 200;

    /** How many of the shown lines the debug log records. */
    private static final int MAX_LOG_LINES = 20;

    private static final String LOG_OPERATION = "File Read";

    private final LoggingCommandSupport log;
    private final StringBuilder         shown = new StringBuilder();

    /**
     * @param log where {@link #logShownContent} records what was shown
     */
    NumberedListing(LoggingCommandSupport log) {
        this.log = log;
    }

    /**
     * Prints one line under its number, and keeps it for the debug log.
     *
     * @param number the line's number, counting from one
     * @param line   the line, without its line ending
     */
    void print(int number, String line) {
        String cut      = line.length() > MAX_LINE_LENGTH
                          ? line.substring(0, MAX_LINE_LENGTH) + "... (truncated)"
                          : line;
        String numbered = ReadCommand.numberedLine(number, cut);
        UnifiedOutput.print(numbered);
        shown.append(numbered);
    }

    /** Records in the debug log how much was shown, and the first lines of it. */
    void logShownContent() {
        String   content      = shown.toString();
        String[] contentLines = content.split("\n");
        log.logDebug(LOG_OPERATION, String.format("CONTENT_LENGTH: %d characters", content.length()));

        StringBuilder limitedContent = new StringBuilder();
        int           linesToLog     = Math.min(contentLines.length, MAX_LOG_LINES);
        for (int i = 0; i < linesToLog; i++) {
            limitedContent.append(contentLines[i]).append("\n");
        }
        if (contentLines.length > MAX_LOG_LINES) {
            limitedContent.append(String.format("... (%d more lines not shown) ...\n",
                                                contentLines.length - MAX_LOG_LINES));
        }
        log.logDebug(LOG_OPERATION, "=== FILE CONTENT START ===");
        log.logDebug(LOG_OPERATION, limitedContent.toString());
        log.logDebug(LOG_OPERATION, "=== FILE CONTENT END ===");
    }
}
