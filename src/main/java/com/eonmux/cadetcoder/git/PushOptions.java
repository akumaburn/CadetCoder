package com.eonmux.cadetcoder.git;

/**
 * How a push is carried out: {@code --force}, {@code --branch} and {@code --set-upstream}.
 *
 * <p>Immutable.</p>
 *
 * @param history  whether the remote's history may be overwritten with this branch's
 * @param branch   the branch to push, or {@code null} for the current one and its upstream
 * @param upstream whether the pushed branch is recorded as this branch's upstream
 */
public record PushOptions(History history, String branch, Upstream upstream) {

    /** The current branch, pushed only if the remote can fast-forward to it, tracking unchanged. */
    public static final PushOptions ORDINARY = new PushOptions(History.KEEP, null, Upstream.LEAVE);

    /**
     * Refuses a missing choice, which would leave the push to guess.
     *
     * @param history  whether the remote's history may be overwritten
     * @param branch   the branch to push, or {@code null} for the current one
     * @param upstream whether the upstream is recorded
     */
    public PushOptions {
        java.util.Objects.requireNonNull(history, "history");
        java.util.Objects.requireNonNull(upstream, "upstream");
    }

    /** What a push may do to the remote's history. */
    public enum History {

        /** Only what the remote can fast-forward to: the remote refuses anything else. */
        KEEP,

        /** Whatever this branch holds, discarding commits only the remote has. */
        OVERWRITE
    }

    /** Whether a push records which remote branch this one tracks, as {@code git push -u} does. */
    public enum Upstream {

        /** The tracking configuration is left as it is. */
        LEAVE,

        /** The pushed branch is recorded as this branch's upstream once the push succeeds. */
        RECORD
    }
}
