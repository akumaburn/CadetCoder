package com.eonmux.cadetcoder.commands;

import java.util.function.BiConsumer;

/**
 * The log entries a command's collaborators make on the command's behalf.
 *
 * <p>A collaborator that logged for itself would write under its own name and miss the command's
 * execution context, so the command hands over its own logging methods instead, and every entry
 * reads as the command's.</p>
 *
 * <p>Immutable; as thread-safe as the methods it was given.</p>
 */
final class CommandLog {

    private final BiConsumer<String, String> steps;
    private final BiConsumer<String, String> warnings;
    private final BiConsumer<String, String> quietErrors;

    /**
     * @param steps       records a step and its detail
     * @param warnings    records an operation and a warning about it
     * @param quietErrors records an operation and a failure the command reports in its own words
     */
    CommandLog(BiConsumer<String, String> steps, BiConsumer<String, String> warnings,
               BiConsumer<String, String> quietErrors) {
        this.steps       = steps;
        this.warnings    = warnings;
        this.quietErrors = quietErrors;
    }

    /**
     * Records a step of the command.
     *
     * @param step   what the command is doing
     * @param detail the detail of it
     */
    void step(String step, String detail) {
        steps.accept(step, detail);
    }

    /**
     * Records something unexpected that the command copes with.
     *
     * @param operation where it happened
     * @param message   what happened
     */
    void warning(String operation, String message) {
        warnings.accept(operation, message);
    }

    /**
     * Records a failure without printing it, for one the caller reports to the user itself.
     *
     * @param operation where it happened
     * @param message   what went wrong
     */
    void errorQuietly(String operation, String message) {
        quietErrors.accept(operation, message);
    }
}
