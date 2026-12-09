package com.eonmux.cadetcoder.harness.model.lang;

/**
 * A model cannot be read as a program.
 *
 * <p>Raised before anything runs -- for a malformed statement, but also for a name the program never
 * defines. Catching a typo at parse time matters more here than in most languages: a model that
 * refers to something that is not there would otherwise fail in the middle of a replay, where the
 * damage looks like evidence against the theory rather than a slip in writing it down.</p>
 */
public final class ModelSyntaxException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * @param message what is wrong
     * @param line    where in the source
     * @param column  where on that line
     */
    public ModelSyntaxException(String message, int line, int column) {
        super(at(line, column) + message);
    }

    /**
     * @param message what is wrong
     * @param line    where in the source
     * @param column  where on that line
     * @param cause   what failed to read it
     */
    public ModelSyntaxException(String message, int line, int column, Throwable cause) {
        super(at(line, column) + message, cause);
    }

    /**
     * @param message what is wrong, about the program as a whole
     */
    public ModelSyntaxException(String message) {
        super(message);
    }

    private static String at(int line, int column) {
        return "line " + line + ", column " + column + ": ";
    }
}
