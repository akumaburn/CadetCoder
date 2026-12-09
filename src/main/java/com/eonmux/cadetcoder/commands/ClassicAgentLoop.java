package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.SystemPromptProvider;
import com.eonmux.cadetcoder.ai.UberMode;
import com.eonmux.cadetcoder.ai.parsing.ActionBlockParser;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.jobs.BackgroundNotices;
import com.eonmux.cadetcoder.net.LLMContextOverflowException;
import com.eonmux.cadetcoder.net.LLMException;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.Ticker;

import java.util.HashMap;
import java.util.Map;

/**
 * The classic agent loop, run to its end: one model reply, one action, again.
 *
 * <h2>Why this is a loop and not a recursion</h2>
 *
 * <p>Budgets are opt-in, so a run can take as many steps as its task needs, and a step that ended
 * by calling the next one would make the stack as deep as the run is long. {@link IterativeExecutor}
 * cannot drive these steps itself: it ends any run whose step comes back without a next prompt, and
 * there is nobody to prompt between one action and the next.</p>
 *
 * <p>Not thread-safe: it belongs to one {@link AgentCommand}, whose run is driven by one thread.</p>
 */
final class ClassicAgentLoop {

    private final AgentCommand         agent;
    private final ClassicAgentAction   actions;
    private final HarnessSettings      settings;
    private final AgentHistoryFit      historyFit;
    /** The principles the system prompt is sent led by, which count against the budget. */
    private final SystemPromptProvider principles;
    /** The timers that came due and the jobs that ended or still run, told each step. */
    private final BackgroundNotices    notices;
    /** What the run's time is measured on: a reply's wait, and the reading of an action block. */
    private final Ticker               ticker;
    /** Reads an action block in the model's reply. */
    private final ActionBlockParser    blocks;

    /**
     * @param agent   the command this loop runs for: its model, its index, its interruption, its
     *                completion check and its settings
     * @param actions what runs the actions the model proposes
     */
    ClassicAgentLoop(AgentCommand agent, ClassicAgentAction actions) {
        this.agent      = agent;
        this.actions    = actions;
        this.settings   = agent.settings();
        this.historyFit = new AgentHistoryFit(settings.conversation().model(), settings.compaction());
        this.principles = settings.conversation().model().principles();
        this.notices    = settings.background().notices();
        this.ticker     = settings.conversation().ticker();
        this.blocks     = new ActionBlockParser(ticker);
    }

    /**
     * Takes steps until the run comes to something.
     *
     * <p>A step the model or the person cannot carry on -- the model unreachable, no model to ask,
     * or the person cancelling a question -- ends the run as a failure: what it costs is the run,
     * not the session.</p>
     *
     * @param context the run's context, which carries its state between steps
     * @return what the run came to
     */
    StepResult run(Map<String, Object> context) {
        while (true) {
            try {
                StepResult finished = oneStep(context);
                if (finished != null) {
                    return finished;
                }
            } catch (LLMException | IllegalStateException | InputCancelled e) {
                OutputFormatter.printError("Agent execution error: " + e.getMessage());
                return StepResult.failure("Agent failed: " + e.getMessage(), context);
            }
        }
    }

    /**
     * One turn of the loop: think, propose, run.
     *
     * @return what the run came to, or {@code null} to take another turn
     */
    private StepResult oneStep(Map<String, Object> context) {
        AgentState state = (AgentState) context.get("agentState");
        StepResult stop  = reasonToStop(state, context);
        if (stop != null) {
            return stop;
        }
        beginStep(state, context);
        Prompt prompt = prompted(state, context);
        // Asked again here because building the prompt searches the index, which is not instant: an
        // interruption during it would otherwise still cost a whole model request.
        if (agent.shouldInterrupt()) {
            owedAgain();
            return interrupted(context);
        }
        String reply = askFitting(state, context, prompt);
        if (reply == null) {
            owedAgain();
            context.put("step", "handle_error");
            return StepResult.continuing("AI response failed", context,
                                  "The AI failed to respond. Should we retry this step? (yes/no)");
        }
        delivered(context);
        return actOn(state, context, reply);
    }

    /**
     * The two halves of one step's prompt.
     *
     * @param system what the agent is
     * @param user   where the run stands
     */
    private record Prompt(String system, String user) {
    }

    /** The step's prompt, with older outputs left out when it has grown past the trigger. */
    private Prompt prompted(AgentState state, Map<String, Object> context) {
        int    timeBudgetSec = (int) context.getOrDefault("timeoutSec", AgentOptions.UNLIMITED);
        String systemPrompt  = AgentPrompts.system(state, timeBudgetSec, settings);
        String userPrompt    = fitted(state, context, systemPrompt, userPrompt(state, context));
        if ((boolean) context.get("verboseMode")) {
            OutputFormatter.printInfo("Agent reasoning...");
        }
        return new Prompt(systemPrompt, userPrompt);
    }

    /**
     * Opens the step: what the person sent while the last one ran joins the history, and a marked
     * boundary opens the step's navigable section so a long run can be scanned.
     */
    private static void beginStep(AgentState state, Map<String, Object> context) {
        for (String message : QueuedMessages.in(context).take()) {
            state.addMessage(message);
        }
        state.incrementStep();
        OutputFormatter.printIteration("Step " + state.getCurrentStep());
    }

    /**
     * Building the prompt withdrew any timer firing and any job ending that had come due; when the
     * prompt is not going to be sent they are owed again rather than spent on nobody.
     */
    private void owedAgain() {
        notices.undelivered();
    }

    /** The prompt was answered, so everything it carried reached the model. */
    private void delivered(Map<String, Object> context) {
        notices.delivered();
        QueuedMessages.in(context).delivered();
    }

    /**
     * What the reply proposed: the format asked for again, the completion checked, or an action run.
     *
     * @return what the run came to, or {@code null} to take another turn
     */
    private StepResult actOn(AgentState state, Map<String, Object> context, String reply) {
        AgentAction action = AgentActions.from(reply, blocks);
        if (action == null) {
            askForTheFormatAgain(context, reply);
            return null;
        }
        // A response parsed cleanly, so every correction the prompt carried has now been read. A
        // correction left in the context would be repeated in every prompt for the rest of the run;
        // the guard sets its guidance again for a proposal it refuses again.
        context.remove("agentParseFailed");
        context.remove("loopGuidance");
        context.remove("uberChallenge");
        context.remove(AgentCompletionCheck.JOBS_QUESTION);

        boolean completion = action.command().equals("complete");
        if (!completion) {
            filePlan(context, reply);
            return actions.run(state, context, action);
        }
        if (agent.questionedCompletion(state, context, action.result())) {
            return null;
        }
        state.markComplete();
        OutputFormatter.printSuccess("Agent task completed: " + action.result());
        return StepResult.success("Agent completed successfully", context);
    }

    /**
     * The plan the run filed before any work, captured once: the closing questions quote it back
     * verbatim instead of trusting the run to recall it, because a plan asked for from memory is
     * rebuilt out of whatever the exploration turned up. A completion claim files nothing -- a plan
     * stated at claim time is an account of what was already done.
     */
    private void filePlan(Map<String, Object> context, String reply) {
        if (!UberMode.isOn(settings.ai()) || context.get("plan") != null) {
            return;
        }
        String prose = ChatActions.planProse(reply);
        if (!prose.isBlank()) {
            context.put("plan", prose);
        }
    }

    /**
     * Remembers a reply that proposed nothing, so the next prompt re-states the required action
     * format rather than silently re-prompting with no feedback.
     */
    private void askForTheFormatAgain(Map<String, Object> context, String reply) {
        agent.logWarning("parseAction", "Could not parse agent action from AI response: " + reply);
        OutputFormatter.printWarning("Could not parse agent action");
        context.put("agentParseFailed", Boolean.TRUE);
    }

    /**
     * Why this run should stop before taking another step, or {@code null} to take one.
     *
     * <p>A finished run is a re-entry guard, not the announcement: the step that marked the task
     * complete announced it. Both budgets are opt-in, enforced only when the caller asked for
     * one.</p>
     */
    private StepResult reasonToStop(AgentState state, Map<String, Object> context) {
        if (agent.shouldInterrupt()) {
            return interrupted(context);
        }
        if (state.isComplete()) {
            return StepResult.success("Agent completed successfully", context);
        }
        if (state.isOutOfSteps()) {
            OutputFormatter.printWarning("Agent reached the requested limit of " + state.maxSteps()
                                         + " steps without completing the task");
            return StepResult.success("Agent reached maximum steps", context);
        }
        int timeBudgetSec = (int) context.getOrDefault("timeoutSec", AgentOptions.UNLIMITED);
        if (state.isTimedOut(timeBudgetSec)) {
            OutputFormatter.printWarning("Agent reached its time budget (" + timeBudgetSec
                                         + "s) without completing the task");
            return StepResult.success("Agent timed out", context);
        }
        return null;
    }

    /**
     * A run the user took back: a clean termination, but not a finished task.
     *
     * <p>Reported as {@link com.eonmux.cadetcoder.util.ExitCode#INTERRUPTED} rather than as success. The
     * termination being clean is about the agent's state -- nothing is half-written and the ledger
     * is whole -- and says nothing about whether the work was done, so a script that ran
     * {@code cadet agent} is not told the task was completed when a person stopped it part-way.</p>
     */
    private static StepResult interrupted(Map<String, Object> context) {
        OutputFormatter.printWarning("Agent execution interrupted by user request");
        return StepResult.interrupted("Agent interrupted by user", context);
    }

    private String userPrompt(AgentState state, Map<String, Object> context) {
        return AgentPrompts.user(state, context, new AgentPrompts.Surroundings(
                agent.getContextEngine(), settings.project().repository(), notices));
    }

    /** The user prompt, built again with older outputs left out once it passes the trigger. */
    private String fitted(AgentState state, Map<String, Object> context, String systemPrompt,
                          String userPrompt) {
        String note = historyFit.fit(state, principles.compose(systemPrompt), userPrompt);
        if (note == null) {
            return userPrompt;
        }
        OutputFormatter.printInfo("Context compacted: " + note + ".");
        return rebuilt(state, context);
    }

    /** The user prompt, built again with older outputs left out after a refusal for length. */
    private String fittedAfterRefusal(AgentState state, Map<String, Object> context,
                                      String systemPrompt, String userPrompt) {
        String note = historyFit.fitAfterRefusal(
                state, principles.compose(systemPrompt), userPrompt);
        if (note == null) {
            return userPrompt;
        }
        OutputFormatter.printInfo("The prompt was too long for the model. Context compacted: "
                                  + note + ". Asking again.");
        return rebuilt(state, context);
    }

    /**
     * The user prompt built again. Building the prompt withdrew any timer firing and any job ending
     * that had come due, and the prompt built again has to carry them.
     */
    private String rebuilt(AgentState state, Map<String, Object> context) {
        notices.undelivered();
        return userPrompt(state, context);
    }

    /**
     * The model's reply to this step, asked once more with older outputs left out when the
     * provider refuses the prompt as too long.
     *
     * @return the reply, or {@code null} when the request failed (already reported)
     */
    private String askFitting(AgentState state, Map<String, Object> context, Prompt prompt) {
        try {
            return reply(prompt.system(), prompt.user());
        } catch (LLMContextOverflowException tooLong) {
            String smaller = fittedAfterRefusal(state, context, prompt.system(), prompt.user());
            if (smaller.equals(prompt.user())) {
                OutputFormatter.printError("AI response failed: " + tooLong.getMessage());
                return null;
            }
            return askTheModel(prompt.system(), smaller);
        } catch (LLMException | IllegalStateException e) {
            OutputFormatter.printError("AI response failed: " + e.getMessage());
            return null;
        }
    }

    /**
     * The model's reply to this step.
     *
     * @return the reply, or {@code null} when the request failed (already reported)
     */
    private String askTheModel(String systemPrompt, String userPrompt) {
        try {
            return reply(systemPrompt, userPrompt);
        } catch (LLMException | IllegalStateException e) {
            OutputFormatter.printError("AI response failed: " + e.getMessage());
            return null;
        }
    }

    /**
     * The model's reply, logged.
     *
     * @throws LLMException          when the completion call failed
     * @throws IllegalStateException when no AI client is available at all
     */
    private String reply(String systemPrompt, String userPrompt) {
        agent.logAIStart("agent-ai", userPrompt, new HashMap<>());
        long   started = ticker.nanos();
        String reply   = agent.completions().complete(new PromptData(systemPrompt, userPrompt),
                                                       new HashMap<>());
        agent.logAIComplete("agent-ai", reply, ticker.since(started).toMillis());
        return reply;
    }
}
