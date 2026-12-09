package com.eonmux.cadetcoder.commands;

/**
 * The person at the terminal typed {@code exit} or {@code quit} instead of answering a step's
 * question.
 *
 * <p>Unchecked because it travels from the question, deep inside a step, to the run loop's own
 * handler, which reports it and ends the run with exit code 1. A cancellation must end the step;
 * it is never replaced by a default answer.</p>
 */
final class InputCancelled extends RuntimeException {

    private static final long serialVersionUID = 1L;

    InputCancelled() {
        super("User cancelled input");
    }
}
