package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.parsing.AIAction;

import java.util.Objects;

/**
 * What running one action came to.
 *
 * <h2>Why the failure is classified and not just reported</h2>
 *
 * <p>The text of a failure is for the model to read; the kind of failure is for the loop to act on.
 * A file that is not where the model thought can be looked for; a refused path cannot. Keeping the
 * kind as a named vocabulary rather than a substring test on the message means a reworded message
 * cannot quietly turn a recoverable failure into an unrecoverable one.</p>
 *
 * <p>Immutable, so thread-safe.</p>
 *
 * @param success      whether the action did what it was asked
 * @param output       what it produced; never {@code null}
 * @param errorType    which kind of failure, from the vocabulary below; {@code null} on success
 * @param errorDetails what specifically went wrong, for recovery to read; {@code null} on success
 * @param action       the action as it was put to its command, or refused before it reached it,
 *                     with its paths repaired once they were; what the model is told ran. Never
 *                     {@code null}
 */
record ActionOutcome(boolean success, String output, String errorType, String errorDetails,
                     AIAction action) {

    /** The action's arguments did not meet the command's requirements. */
    static final String VALIDATION = "validation";
    /** A path or command the security policy refuses. */
    static final String SECURITY = "security";
    /** The command ran and reported failure. */
    static final String EXECUTION = "execution";
    /** The named file is not there. */
    static final String FILE_NOT_FOUND = "file_not_found";
    /** The file is there but cannot be read or written. */
    static final String PERMISSION = "permission";

    /** Something went wrong that nothing here can name. */
    static final String UNKNOWN = "unknown";

    ActionOutcome {
        output = output != null ? output : "";
        Objects.requireNonNull(action, "action");
    }

    /**
     * An action that did what it was asked.
     *
     * @param action the action as it was put to its command
     * @param output what it produced
     * @return the outcome
     */
    static ActionOutcome succeeded(AIAction action, String output) {
        return new ActionOutcome(true, output, null, null, action);
    }

    /**
     * An action that failed, classified.
     *
     * @param action  the action as it was put to its command
     * @param output  what it produced, or why it was refused
     * @param failure which kind of failure, and what specifically went wrong
     * @return the outcome
     */
    static ActionOutcome failed(AIAction action, String output, ActionFailureKind failure) {
        return new ActionOutcome(false, output, failure.errorType(), failure.errorDetails(), action);
    }
}
