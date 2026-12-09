package com.eonmux.cadetcoder.ai.parsing;

/**
 * Represents an action determined by the AI.
 *
 * <p>Immutable: the arguments are copied on the way in and on the way out, so the action the
 * loop guard recognised is the action that was proposed, whatever is done to a copy of it.</p>
 *
 * @param command     the command to run
 * @param arguments   what to run it with; {@code null} is taken as none
 * @param explanation why the model proposed it
 */
public record AIAction(String command, String[] arguments, String explanation) {

    public AIAction {
        arguments = arguments == null ? new String[0] : arguments.clone();
    }

    /** @return a copy of the arguments; empty when the action carries none */
    @Override
    public String[] arguments() {
        return arguments.clone();
    }

    /**
     * The same action with other arguments.
     *
     * @param replaced the arguments to run it with instead
     * @return a new action; this one is unchanged
     */
    public AIAction withArguments(String[] replaced) {
        return new AIAction(command, replaced, explanation);
    }

    /** @return the arguments joined by spaces */
    public String argumentLine() {
        return String.join(" ", arguments);
    }
}
