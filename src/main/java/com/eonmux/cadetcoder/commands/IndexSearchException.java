package com.eonmux.cadetcoder.commands;

/**
 * A search of the project index that failed for a reason other than an unparseable query.
 *
 * <p>The failure is carried as it was thrown, because the user is shown its own type and
 * message, and those are what say whether the index is missing, locked or closed.</p>
 *
 * <p>Immutable.</p>
 */
final class IndexSearchException extends Exception {

    private static final long serialVersionUID = 1L;

    private final Exception failure;

    /**
     * @param failure what the index threw
     */
    IndexSearchException(Exception failure) {
        super("Search of the project index failed: " + failure.getMessage(), failure);
        this.failure = failure;
    }

    /**
     * What the index threw.
     *
     * @return the original failure
     */
    Exception failure() {
        return failure;
    }
}
