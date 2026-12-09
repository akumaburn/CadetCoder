package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.util.Ticker;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * One agent run, as it stands: what was asked, what has been done, and whether it is finished.
 *
 * <h2>Why the ticker is supplied rather than read</h2>
 *
 * <p>A time budget is only testable if the test can move time on. Reading
 * {@code System.nanoTime()} here would make the timeout assertions depend on a real wait, which is
 * either slow or flaky and usually both. It is a ticker and not a clock because the budget is a
 * duration, and a clock set forward or back would end a run early or let it run on.</p>
 *
 * <p>Not thread-safe: one run is driven by one thread, a step at a time.</p>
 */
final class AgentState {

    private final String             task;
    private final int                maxSteps;
    private final Ticker             ticker;
    private final long               startedNanos;
    private final List<ActionResult> executedActions = new ArrayList<>();
    private final List<Message>      messages        = new ArrayList<>();

    /**
     * Loop protection for this agent run, so an agent that keeps re-running one command does not
     * burn its whole step budget on it.
     */
    private final ActionLoopGuard loopGuard = new ActionLoopGuard();

    private int     currentStep    = 0;
    private boolean complete       = false;
    private int     outputsLeftOut = 0;

    /**
     * @param task     what the agent was asked to do
     * @param maxSteps the step budget, or {@link AgentOptions#UNLIMITED}
     * @param ticker   what the run's time budget is measured on
     */
    AgentState(String task, int maxSteps, Ticker ticker) {
        this.task         = task;
        this.maxSteps     = maxSteps;
        this.ticker       = ticker;
        this.startedNanos = ticker.nanos();
    }

    /** Whether the agent has exceeded its time budget of {@code timeoutSec} seconds. */
    boolean isTimedOut(int timeoutSec) {
        return timeoutSec > AgentOptions.UNLIMITED
               && ticker.since(startedNanos).compareTo(Duration.ofSeconds(timeoutSec)) > 0;
    }

    /** @return the step budget, or {@link AgentOptions#UNLIMITED} */
    int maxSteps() {
        return maxSteps;
    }

    /** @return whether the run was given a step budget and has taken every step of it */
    boolean isOutOfSteps() {
        return maxSteps > AgentOptions.UNLIMITED && currentStep >= maxSteps;
    }

    void incrementStep() {
        currentStep++;
    }

    void markComplete() {
        complete = true;
    }

    void addExecutedAction(AgentAction action, int exitCode, String output) {
        executedActions.add(new ActionResult(action, exitCode, output));
    }

    /**
     * Records a message the person sent while the run went on, after the actions that ran so far.
     *
     * @param text what they sent
     */
    void addMessage(String text) {
        messages.add(new Message(executedActions.size(), text));
    }

    /** @return the messages the person sent, oldest first, as a read-only view */
    List<Message> getMessages() {
        return Collections.unmodifiableList(messages);
    }

    /** @return this run's loop guard, never {@code null} */
    ActionLoopGuard getLoopGuard() {
        return loopGuard;
    }

    String getTask() {
        return task;
    }

    int getCurrentStep() {
        return currentStep;
    }

    boolean isComplete() {
        return complete;
    }

    /** @return the actions that ran, oldest first, as a read-only view */
    List<ActionResult> getExecutedActions() {
        return Collections.unmodifiableList(executedActions);
    }

    /** @return how many of the oldest actions have their output left out of the prompt */
    int outputsLeftOut() {
        return outputsLeftOut;
    }

    /**
     * Leaves the output of every action before {@code index} out of the prompt.
     *
     * <p>An output left out stays out. Bringing one back would change the prompt's prefix again on
     * the next step, and a provider serves only an unchanged prefix from its cache.</p>
     *
     * @param index the first action whose output stays in the prompt
     */
    void leaveOutOutputsBefore(int index) {
        outputsLeftOut = Math.max(outputsLeftOut, Math.min(index, executedActions.size()));
    }

    /**
     * One message the person sent, and where it falls among the actions.
     *
     * @param afterActions how many actions had run when it arrived
     * @param text         what they sent
     */
    record Message(int afterActions, String text) {
    }

    /**
     * One step that ran, with what it returned and what it printed.
     *
     * @param action   what the model proposed
     * @param exitCode what the command returned
     * @param output   what it printed
     */
    record ActionResult(AgentAction action, int exitCode, String output) {
    }
}
