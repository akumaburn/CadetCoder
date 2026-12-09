package com.eonmux.cadetcoder.harness.model.lang;

/**
 * A model failed while it was running.
 *
 * <p>Every one of these is a fact about the model rather than about the world, which is why
 * certification records it as a model error and never as evidence that reality misbehaved. Reading
 * a field that is not there, dividing by zero, running past the step limit and editing a frozen
 * observation all arrive here, each naming the line it happened on.</p>
 */
public final class ModelRuntimeException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int line;

    /**
     * @param message what went wrong
     * @param line    which line of the model was running
     * @param column  where on that line
     */
    public ModelRuntimeException(String message, int line, int column) {
        super(at(line, column) + message);
        this.line = line;
    }

    /**
     * @param message what went wrong
     * @param line    which line of the model was running
     * @param column  where on that line
     * @param cause   what the host raised when it went wrong
     */
    public ModelRuntimeException(String message, int line, int column, Throwable cause) {
        super(at(line, column) + message, cause);
        this.line = line;
    }

    /**
     * @param message what went wrong, not tied to any line of the model
     */
    public ModelRuntimeException(String message) {
        super(message);
        this.line = 0;
    }

    /** Which line of the model failed, or {@code 0} when the failure is not tied to one. */
    public int line() {
        return line;
    }

    private static String at(int line, int column) {
        return "line " + line + ", column " + column + ": ";
    }
}
