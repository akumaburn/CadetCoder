package com.eonmux.cadetcoder.logging;

/**
 * What a security check decided about one request.
 *
 * <p>A check that cannot read a command does not refuse it: it sends the command to the person or
 * to the safety check, and their answer is logged as its own event. That first step is therefore
 * an outcome of its own, because logged as refused it would print "BLOCKED" over a command that
 * then runs.</p>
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

    /** @return the outcome as it is printed */
    public String label() {
        return label;
    }
}
