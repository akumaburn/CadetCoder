package com.eonmux.cadetcoder.logging;

/**
 * Whether an operation on a file or over a protocol did what it was asked.
 *
 * <p>What a log line reports about an operation, not a switch for how it is logged: both outcomes
 * are logged the same way, with a different word and mark.</p>
 */
public enum OperationOutcome {

    /** The operation did what it was asked. */
    SUCCEEDED("SUCCESS"),

    /** The operation failed. */
    FAILED("FAILED");

    /** The one HTTP status a request this tool makes counts as answered. */
    private static final int HTTP_OK = 200;

    private final String label;

    OperationOutcome(String label) {
        this.label = label;
    }

    /**
     * The outcome of an HTTP request, by the status it was answered with.
     *
     * @param status the HTTP status code
     * @return {@link #SUCCEEDED} for 200, {@link #FAILED} for anything else
     */
    public static OperationOutcome forHttpStatus(int status) {
        return status == HTTP_OK ? SUCCEEDED : FAILED;
    }

    /** @return the outcome as a log line spells it */
    public String label() {
        return label;
    }
}
