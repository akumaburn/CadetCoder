package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.util.function.Supplier;

/**
 * A notebook cell's source, typed by the person line by line up to a line that says {@code EOF}.
 *
 * <p>Reads from whatever owns the person's input, so it is used by one thread at a time: the one
 * running the command that asked.</p>
 */
final class InteractiveCellSource {

    private static final String END = "EOF";

    private InteractiveCellSource() {
    }

    /**
     * Asks for a cell's source and reads it.
     *
     * @return every line typed before {@code EOF} or the end of input, each followed by a newline
     */
    static String read() {
        OutputFormatter.printInfo("Enter cell content (type 'EOF' on a new line to finish):");
        Supplier<String> lines   = TypedLines.source();
        StringBuilder    content = new StringBuilder();
        for (String line = lines.get(); line != null && !line.equals(END); line = lines.get()) {
            content.append(line).append('\n');
        }
        return content.toString();
    }
}
