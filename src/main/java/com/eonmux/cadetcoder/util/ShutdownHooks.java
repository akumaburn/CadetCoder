package com.eonmux.cadetcoder.util;

/**
 * Registers work to run when the process exits.
 *
 * <p>The JVM refuses a new hook once it has begun to shut down, and it refuses with an
 * {@link IllegalStateException}. A logger that is first used inside another hook, such as the one
 * that saves the session, then failed to start, and the failure escaped into the save. The save
 * was lost, and with it the conversation that a later {@code --continue} restores. When the
 * process is already exiting, there is nothing to register for: the caller is already inside the
 * shutdown it wanted to take part in.</p>
 */
public final class ShutdownHooks {

    private ShutdownHooks() {
    }

    /**
     * Runs {@code work} when the process exits, unless it is exiting already.
     *
     * @param name the hook thread's name
     * @param work what to run
     * @return whether the hook was registered; {@code false} when shutdown is in progress
     */
    public static boolean register(String name, Runnable work) {
        try {
            Runtime.getRuntime().addShutdownHook(new Thread(work, name));
            return true;
        } catch (IllegalStateException shuttingDown) {
            return false;
        }
    }
}
