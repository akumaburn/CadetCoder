package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Content typed in line by line after {@code write -i} starts, up to a line reading {@code EOF}.
 *
 * <p>Immutable; each {@link #read} call reads afresh from the terminal.</p>
 */
final class TypedContent {

    /** How many lines go by between checks of whether the user asked to stop. */
    private static final int STOP_CHECK_LINES = 100;

    private final CommandLog      log;
    private final BooleanSupplier stopRequested;

    /**
     * @param log           the command's log
     * @param stopRequested answers whether the user has asked the command to stop
     */
    TypedContent(CommandLog log, BooleanSupplier stopRequested) {
        this.log           = log;
        this.stopRequested = stopRequested;
    }

    /**
     * Prompts for content and reads it, each line ended with the platform's line separator.
     *
     * @param limit the most content allowed, checked before each line is added so the content
     *              never goes over it
     * @return the content, or empty when the user stopped the command or the limit was exceeded
     */
    Optional<String> read(ContentLimit limit) {
        log.step("Interactive mode", "Waiting for user input");
        OutputFormatter.printInfo("Enter content (type 'EOF' on a new line to finish):");
        long             separatorBytes = System.lineSeparator().getBytes(StandardCharsets.UTF_8).length;
        Supplier<String> lines          = TypedLines.source();
        StringBuilder    typed          = new StringBuilder();
        long             typedBytes     = 0;
        int              lineCount      = 0;
        for (String line = lines.get(); line != null && !"EOF".equals(line); line = lines.get()) {
            if (++lineCount % STOP_CHECK_LINES == 0 && stopRequested.getAsBoolean()) {
                log.step("Interactive input", "Interrupted by user after " + lineCount + " lines");
                OutputFormatter.printWarning("Operation interrupted by user");
                return Optional.empty();
            }
            long lineBytes = line.getBytes(StandardCharsets.UTF_8).length + separatorBytes;
            if (!limit.admits(typedBytes + lineBytes)) {
                limit.reportExceeded(log, "Interactive input");
                return Optional.empty();
            }
            typed.append(line).append(System.lineSeparator());
            typedBytes += lineBytes;
        }
        log.step("Interactive input", "Received " + lineCount + " lines of content");
        return Optional.of(typed.toString());
    }
}
