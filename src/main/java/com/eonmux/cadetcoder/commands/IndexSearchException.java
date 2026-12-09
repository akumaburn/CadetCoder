package com.eonmux.cadetcoder.commands;

/**
 * A search of the project index that could not open or read the index.
 *
 * <p>The failure is carried as it was thrown, because its message is what says whether the index
 * is missing, locked or closed.</p>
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
