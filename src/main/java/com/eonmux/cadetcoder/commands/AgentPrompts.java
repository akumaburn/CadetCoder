package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.UberMode;
import com.eonmux.cadetcoder.context.ContextEngine;
import com.eonmux.cadetcoder.git.RepositoryContext;
import com.eonmux.cadetcoder.jobs.BackgroundNotices;
import com.eonmux.cadetcoder.prompts.PromptTemplateEngine;
import com.eonmux.cadetcoder.prompts.TemplatePromptBuilder;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * What the agent is told, each step.
 *
 * <h2>Why the system prompt has a fallback</h2>
 *
 * <p>The command list opens the prompt, ahead of the template; see {@link CommandCatalog}. The
 * maintained template carries the capabilities, the step-by-step loop and both reply formats. If
 * the template engine cannot render it for any reason, an agent with no system prompt at all would
 * propose replies nothing can read; the inline prompt is the smallest
 * thing that still states the format, so a template failure costs quality rather than the run.</p>
 *
 * <p>Thread-safe: it holds no state.</p>
 */
final class AgentPrompts {

    /** What stands in place of an output left out to fit the model's context window. */
    static final String LEFT_OUT = "[left out to fit the model's context window]";

    /**
     * What a step's user prompt is told besides the run itself.
     *
     * @param project    where relevant snippets are searched for
     * @param repository where the work stands in the project's repository
     * @param notices    the timers that came due and the jobs that ended or still run
     */
    record Surroundings(ContextEngine project, RepositoryContext repository,
                        BackgroundNotices notices) {
    }

    private AgentPrompts() {}

    /**
     * The agent's system prompt for one step.
     *
     * @param state          the run so far
     * @param timeoutSeconds this run's wall-clock budget, or {@link AgentOptions#UNLIMITED}
     * @param settings       the settings the run is held to, which say whether it is driven to the
     *                       end and how many workers run at once
     * @return the prompt
     */
    static String system(AgentState state, int timeoutSeconds, HarnessSettings settings) {
        PromptTemplateEngine prompts = settings.conversation().model().prompts();
        String rendered = TemplatePromptBuilder.agent(prompts)
                .with("task_description", state != null ? state.getTask() : "(see user request)")
                .with("step_limit", AgentCommand.describeStepBudget(
                        state != null ? state.maxSteps() : AgentOptions.UNLIMITED))
                .with("timeout_minutes", timeoutSeconds > AgentOptions.UNLIMITED
                        ? String.valueOf(Math.max(1, timeoutSeconds / 60))
                        : "no limit")
                .with("available_commands", CommandCatalog.LISTED_ABOVE)
                .build();
        if (rendered != null && !rendered.isBlank()) {
            return UberMode.applyTo(opening(settings) + "\n\n" + rendered, settings.ai(), prompts);
        }
        // The fallback is held to the same contract: a template that renders blank is a reason to
        // say less about how to act, not a reason to stop finishing what was asked for.
        return UberMode.applyTo(fallbackSystem(settings), settings.ai(), prompts);
    }

    /**
     * The command list this agent's prompt opens with.
     *
     * <p>A worker is itself an agent, so it renders the same prompt -- and would be told it can spawn
     * workers, which it cannot. Offering a capability that is refused on use costs a turn and teaches
     * nothing, so the entry is withheld from the only agents that may not use it.</p>
     *
     * @return the list, under its heading
     */
    private static String opening(HarnessSettings settings) {
        return CommandCatalog.promptBlock(CommandCatalog.forThisAgent(settings.world().workers()));
    }

    /** Minimal self-contained agent prompt used only if the agent template cannot be rendered. */
    private static String fallbackSystem(HarnessSettings settings) {
        return opening(settings) + "\n\n"
               + "You are an AI agent that completes tasks one step at a time using these commands.\n\n"
               + "Each step, emit exactly ONE action block:\n"
               + "ACTION_START\nCOMMAND: <command>\nARGS: <arguments>\nREASON: <why>\nACTION_END\n\n"
               + "You will be shown the command's output before the next step. Never repeat the same "
               + "command. When the task is done, respond with 'TASK COMPLETE: <summary>' (or "
               + "'COMMAND: complete ARGS: <summary>') instead of an action block.";
    }

    /**
     * The agent's user prompt for one step: the task, what has been run, what the project says about
     * it, and any correction the last step earned.
     *
     * @param state   the run so far
     * @param context the iterative-execution context, which carries the corrections
     * @param around  the project's index, where the work stands in its repository, and the timers
     *                and jobs the step is told about
     * @return the prompt
     */
    static String user(AgentState state, Map<String, Object> context, Surroundings around) {
        StringBuilder prompt = new StringBuilder();
        prompt.append("Task: ").append(state.getTask()).append("\n\n");

        appendHistory(prompt, state);
        // Before the index snippets: where the work stands is the frame the snippets are read in,
        // and it is a handful of lines against their hundreds.
        prompt.append(around.repository().forPrompt());
        appendProjectContext(prompt, state, around.project());
        appendCorrections(prompt, context);

        prompt.append("Based on the results above, decide the next step. Respond with exactly ONE "
                      + "ACTION_START/ACTION_END block, or 'TASK COMPLETE: <summary>' if the task is done.");
        appendWhatIsTrueNow(prompt, around.notices());
        return prompt.toString();
    }

    /**
     * What is true of this moment rather than of the run: timers that fired, jobs that ended, and
     * jobs still going.
     *
     * <p>Last, and never anywhere else. Placed among the history, a firing would change what every
     * earlier turn looks like each time one came due. It follows the instruction rather than coming
     * before it so the instruction still reads as the thing being answered.</p>
     */
    private static void appendWhatIsTrueNow(StringBuilder prompt, BackgroundNotices notices) {
        // Timers first, then jobs that have just ended: both are true of this moment, not of the
        // run. See BackgroundNotices.
        prompt.append(notices.dueNow());
        // What is still going is true of this moment too, and is what keeps a run from starting the
        // same work twice or waiting on one job when it could start the next beside it.
        prompt.append(notices.stillRunning());
    }

    /**
     * Everything that has run so far, with its exit code and its output, and each message the
     * person sent, in the order they happened.
     */
    private static void appendHistory(StringBuilder prompt, AgentState state) {
        List<AgentState.ActionResult> actions  = state.getExecutedActions();
        List<AgentState.Message>      messages = state.getMessages();
        if (actions.isEmpty() && messages.isEmpty()) {
            return;
        }
        // Named for what it holds. A run with no messages keeps the shorter heading, so its prompt
        // does not change when a message could have arrived but did not.
        prompt.append(messages.isEmpty() ? "Previous actions and their results:\n"
                                         : "Previous actions, their results and the user's"
                                           + " messages:\n");
        int next = 0;
        for (int i = 0; i <= actions.size(); i++) {
            while (next < messages.size() && messages.get(next).afterActions() == i) {
                prompt.append("- The user said: ").append(messages.get(next).text()).append("\n");
                next++;
            }
            if (i < state.outputsLeftOut()) {
                appendActionLeftOut(prompt, actions.get(i));
            } else if (i < actions.size()) {
                appendAction(prompt, actions.get(i));
            }
        }
        prompt.append("\n");
    }

    /** One action that ran, with its exit code and its output. */
    private static void appendAction(StringBuilder prompt, AgentState.ActionResult entry) {
        appendRan(prompt, entry);
        String out = outputShown(entry);
        if (out.isBlank()) {
            return;
        }
        prompt.append("  Output:\n");
        for (String line : out.split("\n")) {
            prompt.append("    ").append(line).append("\n");
        }
    }

    /** One action that ran, with its exit code, its output left out to fit the context window. */
    private static void appendActionLeftOut(StringBuilder prompt, AgentState.ActionResult entry) {
        appendRan(prompt, entry);
        if (!outputShown(entry).isBlank()) {
            prompt.append("  Output: ").append(LEFT_OUT).append("\n");
        }
    }

    /** The command an action ran, and the exit code it ran to. */
    private static void appendRan(StringBuilder prompt, AgentState.ActionResult entry) {
        prompt.append("- ").append(entry.action().command()).append(" ")
              .append(String.join(" ", entry.action().args()))
              .append(" (exit code: ").append(entry.exitCode()).append(")\n");
    }

    /**
     * An action's output as the prompt shows it.
     *
     * @param entry the action that ran
     * @return its output, bounded for the prompt; empty when it printed nothing
     */
    static String outputShown(AgentState.ActionResult entry) {
        String out = entry.output();
        return out == null || out.isBlank() ? "" : truncateForPrompt(out);
    }

    /** What the project's own index has to say about the task. */
    private static void appendProjectContext(StringBuilder prompt, AgentState state,
                                             ContextEngine project) {
        try {
            List<String> snippets = project.searchRelevantSnippets(state.getTask());
            if (snippets.isEmpty()) {
                return;
            }
            prompt.append("Relevant context:\n");
            for (String snippet : snippets.subList(0, Math.min(3, snippets.size()))) {
                prompt.append(snippet).append("\n");
            }
            prompt.append("\n");
        } catch (IOException | IllegalStateException e) {
            // A run is still worth continuing without the index; the person watching is told why the
            // prompt is thinner than usual rather than left to guess.
            OutputFormatter.printWarning("Could not retrieve context: " + e.getMessage());
        }
    }

    /**
     * What the last step got wrong, said concretely.
     *
     * <p>An unparseable reply earns the exact required format, so the model self-corrects rather than
     * repeating it; a refused repetition earns the guard's own words, so the model changes approach
     * rather than proposing the same action again.</p>
     */
    private static void appendCorrections(StringBuilder prompt, Map<String, Object> context) {
        if (context == null) {
            return;
        }
        if (Boolean.TRUE.equals(context.get("agentParseFailed"))) {
            prompt.append("Your previous response could not be parsed. Respond with EXACTLY ONE "
                          + "action block in this format and nothing else:\n")
                  .append("ACTION_START\nCOMMAND: <command>\nARGS: <arguments>\nREASON: <why>\n"
                          + "ACTION_END\n\n");
        }
        if (context.get("loopGuidance") instanceof String) {
            prompt.append((String) context.get("loopGuidance")).append("\n\n");
        }
        // A completion this run claimed and had questioned. Carried like the others rather than
        // asked for at the point of the claim, because the claim ends a step and the question has to
        // be in the NEXT step's prompt to be answered.
        if (context.get("uberChallenge") instanceof String) {
            prompt.append((String) context.get("uberChallenge")).append("\n\n");
        }
        // Jobs still running when the run said it was done, asked about for the same reason.
        if (context.get(AgentCompletionCheck.JOBS_QUESTION) instanceof String question) {
            prompt.append(question).append("\n\n");
        }
    }

    /**
     * Bounds captured command output for inclusion in a prompt, sharing {@link CommandOutputBudget}
     * with the chat loop so the two cannot disagree about how much of a command's result the model
     * is allowed to see.
     */
    private static String truncateForPrompt(String output) {
        return CommandOutputBudget.forPrompt(output == null ? null : output.strip());
    }
}
