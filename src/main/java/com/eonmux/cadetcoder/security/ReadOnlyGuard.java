package com.eonmux.cadetcoder.security;

import com.eonmux.cadetcoder.config.Notices;
import com.eonmux.cadetcoder.config.PermissionMode;

/**
 * The single expression of what {@code --read-only} forbids.
 *
 * <h2>Why this is not a check each command writes for itself</h2>
 *
 * <p>{@code --read-only} is one promise -- "nothing in this run changes the project" -- and a
 * promise kept by five commands out of a dozen is not kept at all. Copies of the check in each
 * mutating command drift in wording and, more importantly, a command written later never gets
 * one, so a hard reset, a commit, a push or a refactor proceeds in a run the user asked to be
 * read-only.</p>
 *
 * <p>Every operation that changes a file in the project or the state of its repository asks here
 * first, so the set of things the flag covers is visible in one place and a new command that
 * forgets to ask is a visible omission rather than an invisible one.</p>
 *
 * <h2>What it does not cover</h2>
 *
 * <p>CadetCoder's own state under the base directory -- the session transcript, the to-do list,
 * the search index -- is not the user's project, and a run that could not record its own progress
 * would not be read-only so much as broken. Those writes proceed.</p>
 *
 * <p>Thread-safe: it holds only the run's permission modes and how a refusal is told, which
 * are.</p>
 */
public final class ReadOnlyGuard {

    private final PermissionModes modes;
    private final Notices         refusals;

    /**
     * @param modes    the permission modes of the run, whose {@code read-only} this enforces
     * @param refusals how a refusal is told to the person
     */
    public ReadOnlyGuard(PermissionModes modes, Notices refusals) {
        this.modes    = java.util.Objects.requireNonNull(modes, "modes");
        this.refusals = java.util.Objects.requireNonNull(refusals, "refusals");
    }

    /**
     * Whether the current run is read-only.
     *
     * <p>Reports nothing: a caller that refuses says so with {@link #refuse}, and one that needs
     * its own message or a different path does neither.</p>
     *
     * @return {@code true} when the session's permission mode is {@code read-only}: chosen with
     *         {@code Shift+Tab} or {@code /permissions}, or set by {@code security.readOnlyMode}
     */
    public boolean isEnabled() {
        return modes.current() == PermissionMode.READ_ONLY;
    }

    /**
     * Tells the person that an operation was refused because the run is read-only.
     *
     * <p>Asked after {@link #isEnabled()} has answered {@code true}; the caller then returns its
     * own failure code. A refusal is an expected answer to a legitimate request, not an error
     * condition, so it is not an exception.</p>
     *
     * @param action what the caller was about to do, as a verb phrase that completes
     *               "Cannot ..." -- for example {@code "write file"} or {@code "push"}
     */
    public void refuse(String action) {
        refusals.error("Cannot " + action + ": read-only mode is enabled");
    }
}
