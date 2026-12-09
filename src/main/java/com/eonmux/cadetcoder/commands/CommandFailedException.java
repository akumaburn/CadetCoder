package com.eonmux.cadetcoder.commands;

/**
 * A command failed with an exception on the thread it ran on, and the failure is being reported on
 * the thread that asked for it.
 *
 * <p>It only carries the cause across threads. {@link CommandRegistry} reports the cause, so the
 * person reads the failure's own message; the wrapper and the full chain go to the log.</p>
 */
public final class CommandFailedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * @param cause what the command threw
     */
    public CommandFailedException(Throwable cause) {
        super(cause);
    }
}
