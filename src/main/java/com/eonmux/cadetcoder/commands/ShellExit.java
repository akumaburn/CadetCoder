package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.logging.SessionLogger;
import com.eonmux.cadetcoder.session.SessionStore;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.OutputRouter;

/**
 * Hands the terminal back when the shell ends, and keeps the session.
 *
 * <h2>Why every step catches {@link Throwable}</h2>
 *
 * <p>Shutdown is exactly where a {@link LinkageError} shows up -- a class not loaded until now cannot
 * be loaded any more -- and an Error is not an Exception, so a guard that catches only exceptions
 * lets it past and the shell exits with a stack trace instead of exiting. None of these steps is
 * worth failing the exit for, nor abandoning the steps after it.</p>
 *
 * <p>Stateless; safe on any thread.</p>
 */
final class ShellExit {

    private static final String SOURCE = "InteractiveShell";

    private ShellExit() {
    }

    /**
     * Ends the session's use of the terminal and saves it.
     *
     * @param sessions the session to save and name
     */
    static void shutDown(SessionStore sessions) {
        step("log session end",
             () -> SessionLogger.getInstance().logSessionEvent(SOURCE, "TUI session ending"));
        restoreConsole();
        step("save the session", sessions::saveSession);
        // Said after the console is back, so it outlives the alternate screen: the session id is
        // what a later 'session resume' needs, and a message drawn inside a TUI that is about to
        // close is a message nobody can read afterwards.
        step("name the session", () -> OutputFormatter.printInfo(
                "Session " + sessions.getCurrentSessionId()
                + " is kept. Open it again with 'session resume "
                + sessions.getCurrentSessionId() + "'."));
        step("log session cleanup",
             () -> SessionLogger.getInstance().logSessionEvent(SOURCE, "Session cleanup completed"));
    }

    /** Stops routing the process's output into the shell, so what is printed next can be read. */
    static void restoreConsole() {
        step("restore the console", () -> OutputRouter.getInstance().stopRouting());
    }

    /**
     * Runs one step, absorbing anything it throws.
     *
     * <p>What went wrong is recorded in the debug log, where it can be read afterwards.</p>
     *
     * @param what a short description of the step, for the log
     * @param step the step to run
     */
    static void step(String what, Runnable step) {
        try {
            step.run();
        } catch (Throwable t) {
            try {
                DebugLogger.getInstance().error(SOURCE, "Could not " + what + " on exit", t);
            } catch (Throwable ignored) {
                // The logger itself is not worth failing the exit for either.
            }
        }
    }
}
