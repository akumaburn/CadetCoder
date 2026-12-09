package com.eonmux.cadetcoder.commands;

/**
 * One step the agent proposed: a command, its arguments, and the reply it was read out of.
 *
 * <h2>Why the whole reply is kept</h2>
 *
 * <p>{@code result} is the model's entire response, not a summary of it. When the command is
 * {@code complete} it is the completion message the run reports; for every other command it is what
 * the warning quotes when a step has to be explained. A field that held only the parsed fragment
 * left both of those with nothing to show.</p>
 *
 * <p>Immutable: the arguments are copied on the way in and on the way out.</p>
 *
 * @param command what to run
 * @param args    what to run it with; {@code null} is taken as none
 * @param result  the model's reply this was read out of
 */
record AgentAction(String command, String[] args, String result) {

    AgentAction {
        args = args == null ? new String[0] : args.clone();
    }

    /** @return a copy of the arguments; empty when the action carries none */
    @Override
    public String[] args() {
        return args.clone();
    }
}
