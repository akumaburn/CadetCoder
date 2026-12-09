package com.eonmux.cadetcoder.git;

/**
 * Whether a commit looks over its staged files first.
 *
 * <p>The lint only warns, about a {@code TODO} marker in a staged file; {@code commit --no-verify}
 * asks for it not to run at all.</p>
 */
public enum PreCommitLint {

    /** Warn about staged files that carry a {@code TODO} marker, then commit. */
    RUN,

    /** Commit without looking. */
    SKIP
}
