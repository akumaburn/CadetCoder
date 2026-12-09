package com.eonmux.cadetcoder.ai.metrics;

/**
 * Where a request's token figures came from.
 *
 * <p>Both are usable, and they are not equally trustworthy: an estimate must be presented as one,
 * so it is never mistaken for billed usage.</p>
 */
public enum TokenSource {

    /** Counted here by {@link TokenEstimator}, because the provider reported nothing. */
    ESTIMATED,

    /** Reported by the provider in the response it sent. */
    PROVIDER_REPORTED
}
