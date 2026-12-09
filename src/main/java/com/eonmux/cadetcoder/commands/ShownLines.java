package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.ProgramOutput;

import java.util.List;

/**
 * How {@code read} shows a range of a file's lines, and what it says about the range it showed.
 *
 * <p>Stateless; it prints to the console, which serializes its own lines.</p>
 */
final class ShownLines {

    /** Where one line of a range goes. */
    @FunctionalInterface
    interface LinePrinter {
        /**
         * @param number the line's number, counting from one
         * @param line   the line, without its line ending
         */
        void print(int number, String line);
    }

    private ShownLines() {
    }

    /**
     * Prints lines {@code startLine} to {@code endLine}, marked as the program's own output.
     *
     * @param lines     the file's lines
     * @param startLine the first line to print, counting from one
     * @param endLine   the last line to print
     * @param printer   where each line goes
     */
    static void print(List<String> lines, int startLine, int endLine, LinePrinter printer) {
        try (ProgramOutput.Block ignored = ProgramOutput.open()) {
            for (int i = startLine - 1; i < endLine; i++) {
                printer.print(i + 1, lines.get(i));
            }
        }
    }

    /**
     * Says the range starts past the end of the file.
     *
     * @param startLine the first line asked for
     * @param lineCount how many lines the file has
     * @return the exit code, 1
     */
    static int reportOffsetPastEnd(int startLine, int lineCount) {
        OutputFormatter.printError("Requested offset " + startLine + " is beyond end of file ("
                                   + lineCount + " lines). Nothing to display.");
        return 1;
    }

    /**
     * Says which lines were shown, when they were not all of them.
     *
     * @param startLine the first line shown
     * @param endLine   the last line shown
     * @param lineCount how many lines the file has
     */
    static void reportShownRange(int startLine, int endLine, int lineCount) {
        if (endLine < lineCount) {
            OutputFormatter.printInfo("Showing lines " + startLine + "-" + endLine + " of " + lineCount);
        }
    }
}
