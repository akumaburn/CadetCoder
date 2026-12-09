package com.eonmux.cadetcoder.commands;

import java.util.Map;

/**
 * One named step of an {@link IterativeCommand}'s step machine.
 *
 * <p>A command keeps its steps in a map from step name to step, so that adding a step is adding an
 * entry rather than another case to a switch that already decides every other step.</p>
 */
@FunctionalInterface
interface IterativeStep {

    /**
     * Takes the step.
     *
     * @param args    the command's arguments
     * @param context the state carried from one step to the next, updated by the step
     * @param reply   what was answered to the previous step's question, or {@code null}
     * @return what the step came to
     */
    IterativeCommand.StepResult take(String[] args, Map<String, Object> context, String reply);
}
