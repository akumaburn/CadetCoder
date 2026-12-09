package com.eonmux.cadetcoder.util;

/**
 * The reason a failure gives, worded for the person who reads it.
 *
 * <p>A Java class name tells the person nothing they can act on, so it never appears here; the
 * type and the stack trace belong in the debug log, which the caller writes. A failure that carries
 * no message is called an internal error, which is what it is.</p>
 *
 * <p>Thread-safe: it holds no state.</p>
 */
public final class FailureReason {

    /** What a failure without a message is called. */
    static final String WITHOUT_A_MESSAGE = "an internal error that gave no reason";

    private FailureReason() {
    }

    /**
     * @param failure what went wrong
     * @return its message, trimmed, or {@link #WITHOUT_A_MESSAGE} when it carries none
     */
    public static String of(Throwable failure) {
        String message = failure == null ? null : failure.getMessage();
        if (message == null || message.isBlank()) {
            return WITHOUT_A_MESSAGE;
        }
        return message.trim();
    }
}
