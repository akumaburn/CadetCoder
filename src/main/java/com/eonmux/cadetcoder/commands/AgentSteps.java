package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.harness.budget.BudgetLimits;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.util.Map;

/**
 * The steps an agent run goes through before it runs: read the invocation, ask for a task when
 * there is none, confirm, start -- and take a step again when the person says to after a failure.
 *
 * <p>Each step that moves on hands the next one back to {@link AgentCommand#executeStep}, rather
 * than calling it here, so the command stays the one place a step is entered.</p>
 *
 * <p>Thread-safe as far as this class goes: it holds no state of its own; the run's context belongs
 * to the one thread that drives it.</p>
 */
final class AgentSteps {

    private final AgentCommand     agent;
    private final AgentHarnessStep harness;
    private final ClassicAgentLoop classicLoop;

    /**
     * @param agent the command whose steps these are: its resumption, its clock and its step entry
     */
    AgentSteps(AgentCommand agent) {
        this.agent       = agent;
        this.harness     = new AgentHarnessStep(agent);
        this.classicLoop = new ClassicAgentLoop(agent, new ClassicAgentAction(
                agent, agent.registry(), agent.settings().conversation().ticker()));
    }

    /**
     * Takes the step the context is at.
     *
     * @param args    the invocation
     * @param context the run's context
     * @param reply   what the person answered, or {@code null}
     * @return what the step came to
     */
    StepResult take(String[] args, Map<String, Object> context, String reply) {
        String step = (String) context.getOrDefault("step", "initial");
        switch (step) {
            case "initial":            return readInvocation(args, context);
            case "get_task":           return takeTaskFromReply(args, context, reply);
            case "confirm_task":       return askToProceed(args, context);
            case "confirm_execution":  return startIfConfirmed(args, context, reply);
            case "execute_agent_step": return classicLoop.run(context);
            case "handle_error":       return retryIfAsked(args, context, reply);
            default:                   return StepResult.success("Unknown step: " + step, context);
        }
    }

    /**
     * Reads the whole invocation once, by the one thing that reads it.
     *
     * <p>What the run is governed by is this context, so the budgets have to be established here: a
     * second reader that saw a vector the options had already been taken out of would find none of
     * them, and put the defaults in their place.</p>
     */
    private StepResult readInvocation(String[] args, Map<String, Object> context) {
        AgentOptions invocation = AgentOptions.parse(args);
        if (invocation.task().length == 0) {
            context.put("step", "get_task");
            return StepResult.continuing("No task description provided", context,
                                  "What task would you like the AI agent to complete?");
        }
        // A resumed run was confirmed when it was first started, and the resume asked for it again.
        AgentResumption resumption = agent.resumption();
        context.put("task", invocation.taskDescription() + resumption.note());
        context.put("timeoutSec", invocation.timeoutSeconds());
        context.put("maxStepCount", invocation.maxSteps());
        context.put("verboseMode", invocation.verbose());
        context.put("preconfirmed", invocation.preconfirmed() || resumption.isResume());
        resumption.carryInto(context);
        context.put("classic", invocation.classic());
        context.put("goalCheck", invocation.goalCheck());
        context.put("budget", invocation.budget());
        context.put("step", "confirm_task");
        return agent.executeStep(args, context, null);
    }

    /** The task, when it had to be asked for. A run with no task at all is cancelled, not guessed. */
    private StepResult takeTaskFromReply(String[] args, Map<String, Object> context, String reply) {
        if (reply == null || reply.trim().isEmpty()) {
            return StepResult.failure("No task provided, agent cancelled", context);
        }
        context.put("task", reply.trim());
        context.put("timeoutSec", AgentOptions.UNLIMITED);
        context.put("maxStepCount", AgentOptions.UNLIMITED);
        context.put("verboseMode", false);
        context.put("classic", false);
        context.put("goalCheck", null);
        context.put("budget", BudgetLimits.unlimited());
        context.put("step", "confirm_task");
        return agent.executeStep(args, context, null);
    }

    /**
     * Asks whether to go ahead, unless the caller already answered.
     *
     * <p>A caller's authority is answered with rather than asked into a void: a worker that reached
     * a yes/no it could not show anyone would take the safe default for an unanswerable
     * confirmation, which is "no", and cancel itself before doing any work.</p>
     */
    private StepResult askToProceed(String[] args, Map<String, Object> context) {
        String task     = (String) context.get("task");
        int    maxSteps = (int) context.get("maxStepCount");
        context.put("step", "confirm_execution");
        if (Boolean.TRUE.equals(context.get("preconfirmed"))) {
            return agent.executeStep(args, context, "yes");
        }
        return StepResult.continuing("Task configured", context,
                              "I'll help you with: \"" + task + "\"\n"
                              + "The agent will run " + AgentCommand.describeStepBudget(maxSteps)
                              + " to complete this task.\n"
                              + "Do you want to proceed? (yes/no)");
    }

    /** Starts the run, under the harness unless {@code --classic} asked for the classic loop. */
    private StepResult startIfConfirmed(String[] args, Map<String, Object> context, String reply) {
        String answer = reply == null ? "" : reply.trim().toLowerCase();
        if (!answer.equals("y") && !answer.equals("yes")) {
            // Nobody authorised the run, so it never started. That is not a failed task.
            return StepResult.interrupted("Agent execution cancelled", context);
        }
        String task     = (String) context.get("task");
        int    maxSteps = (int) context.get("maxStepCount");

        OutputFormatter.printHeader("AI Agent Starting");
        OutputFormatter.printInfo("Task: " + task);
        OutputFormatter.printInfo("Step budget: " + AgentCommand.describeStepBudget(maxSteps));

        if (!Boolean.TRUE.equals(context.get("classic"))) {
            return harness.run(context, task);
        }
        context.put("agentState", new AgentState(task, maxSteps, agent.settings().conversation().ticker()));
        context.put("step", "execute_agent_step");
        return agent.executeStep(args, context, null);
    }

    /** Takes the step again when the person at the terminal said to, and stops when they did not. */
    private StepResult retryIfAsked(String[] args, Map<String, Object> context, String reply) {
        if (reply != null && reply.toLowerCase().contains("yes")) {
            context.put("step", "execute_agent_step");
            return agent.executeStep(args, context, null);
        }
        return StepResult.failure("Agent execution stopped due to error", context);
    }
}
