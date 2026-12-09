package com.eonmux.cadetcoder.harness.certify;

/**
 * How much a replay forgives a model whose rule and representation disagree.
 *
 * <p>A {@code step} that reaches a state {@code parse} would never read from the same observation is
 * drift. Every prediction can still hold, so a run that only explores can live with it; a run about
 * to commit something irreversible cannot.</p>
 */
public enum Grounding {

    /** Drift is reported, and the certificate can still be green. */
    LENIENT,

    /** Drift is fatal: the certificate is green only when the replay found none. */
    STRICT
}
