package com.eonmux.cadetcoder.logging;

/**
 * What a security check decided about one request.
 *
 * <p>A check that cannot read a command does not refuse it: it sends the command to the person or
 * to the safety check, and their answer is logged as its own event. That first step was logged as
 * refused, so every command sent for review printed "BLOCKED" and then ran.</p>
 */
public enum SecurityOutcome {

    /** The request may go ahead. */
    ALLOWED("ALLOWED"),

    /** The request was refused. */
    BLOCKED("BLOCKED"),

    /** The request waits for the person or the safety check to decide. */
    SENT_FOR_REVIEW("SENT FOR REVIEW");

    private final String label;

    SecurityOutcome(String label) {
        this.label = label;
    }

    /**
     * @param allowed whether a two-way check allowed the request
     * @return {@link #ALLOWED} or {@link #BLOCKED}
     */
    public static SecurityOutcome of(boolean allowed) {
        return allowed ? ALLOWED : BLOCKED;
    }

    /** @return the outcome as it is printed */
    public String label() {
        return label;
    }
}
