package com.eonmux.cadetcoder.ui;

/**
 * The interactive shell, as the console device reaches it.
 *
 * <p>Declared here, where {@link OutputRouter} needs it, and implemented by the shell, which is
 * built from the commands above this package; the shell registers itself with the router when it
 * starts.</p>
 *
 * <p>Implementations are called from every command thread while the shell's own thread draws, so
 * each method is safe to call from any thread.</p>
 */
public interface InteractiveSurface {

    /** @param text output to add to the transcript as it was printed, ANSI codes included */
    void appendOutputDirect(String text);

    /**
     * Asks on the shell's input line and waits for the answer.
     *
     * @param prompt what to ask
     * @return the answer, or {@code ""} when the prompt was cancelled
     */
    String getUserInput(String prompt);

    /**
     * Asks for a secret on the shell's input line, without showing it as it is typed.
     *
     * @param prompt what to ask
     * @return the answer, or {@code ""} when the prompt was cancelled or the shell is not running
     */
    String getSecretInput(String prompt);

    /**
     * Asks a yes or no question on the shell's input line.
     *
     * @param message the question
     * @return whether the answer begins with "y"
     */
    boolean getConfirmation(String message);

    /** Asks the shell to leave its event loop. */
    void requestQuit();

    /** Rebuilds the console for a session that has just been switched. */
    void reloadSession();

    /** Clears the console view; the scrollback kept with the session is untouched. */
    void clearConsole();
}
