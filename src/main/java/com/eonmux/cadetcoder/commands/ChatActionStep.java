package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.parsing.AIAction;
import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.ui.CollapsedOutput;
import com.eonmux.cadetcoder.ui.CommandOutputVisibility;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.Ticker;

/**
 * The chat step that runs the action the model proposed, and tells the model what came of it.
 *
 * <h2>Why the loop guard is asked first</h2>
 *
 * <p>There is no iteration ceiling, so lack of progress -- not a step count -- is what ends a run.
 * The guard refuses only repetition that provably cannot make progress (see
 * {@link ActionLoopGuard}), and after being told what repeated and what to do instead, a model that
 * keeps proposing non-productive work is stuck, and nudging it again will not help.</p>
 *
 * <p>Not thread-safe: it belongs to one {@link ChatCommand}.</p>
 */
final class ChatActionStep {

    /** How many action signatures the context keeps for loop detection. */
    private static final int MAX_ACTION_HISTORY_SIZE = 20;

    /** What the model is asked after an action that worked. */
    private static final String WHAT_NEXT =
            "- If more work is required, respond with exactly ONE action in this format and nothing else:\n"
            + "ACTION_START\n"
            + "COMMAND: <one of the available commands>\n"
            + "ARGS: <arguments>\n"
            + "REASON: <why this step is needed>\n"
            + "ACTION_END\n"
            + "- If the request is now fully satisfied, respond with a single line beginning with "
            + "'SUCCESS:' followed by a short summary.\n"
            + "Do not stop until the request is actually complete, and do not use shell commands "
            + "such as 'cat'; only use commands from the available list.";

    /**
     * Two ways to answer a failure, because a model that has read the error and written a
     * corrected command is answering the question in the most direct form there is.
     */
    private static final String FAILURE_CHOICES =
            "\nReply in ONE of two ways: either a new ACTION block "
            + "(ACTION_START ... ACTION_END) with the command to run instead, "
            + "or exactly one word -- 'retry' to try the same command again, "
            + "'skip' to move on without it, or 'stop' to end execution.";

    private final ChatCommand chat;
    private final ActionRun   run;

    /**
     * @param chat the machine this step reports to
     * @param run  what runs the action
     */
    ChatActionStep(ChatCommand chat, ActionRun run) {
        this.chat = chat;
        this.run  = run;
    }

    /**
     * Runs the context's current action, unless the loop guard refuses it.
     *
     * @param context the run's context
     * @return where the machine goes next
     */
    StepResult runCurrentAction(ChatContext context) {
        AIAction     action   = context.getCurrentAction();
        ActionLoopGuard.Decision decision = context.getLoopGuard().check(action.command(),
                                                                         action.arguments());
        if (decision.isBlocked()) {
            return refusedAsRepeated(context, decision);
        }
        track(action, context);
        // The run is about to do something, so uber mode's closing questions start again from the
        // first one; see CompletionChallenge.
        CompletionChallenge.workWasDone(context);
        return ran(context, action);
    }

    /**
     * Runs an action the guard let through, and reports what came of it.
     *
     * <p>The loop guard checks and observes the action as the model proposed it, because it judges
     * what the model keeps asking for: a stand-in repaired the same way every time is the same
     * request every time, and recorded under its repaired form it would never match the next
     * check. The action history keeps the proposed form for the same reason. Everything else after
     * the run speaks of the action as it was dispatched, with its paths repaired: recovery starts
     * from what really failed, the console record names what really ran, and the model is told the
     * path that was read rather than the stand-in it wrote.</p>
     */
    private StepResult ran(ChatContext context, AIAction proposed) {
        chat.logStep("Executing action", ChatActions.describe(proposed));
        ChatActions.announce(proposed);

        Ticker        ticker   = chat.settings().ticker();
        long          started  = ticker.nanos();
        ActionOutcome outcome  = execute(proposed, context);
        long          duration = ticker.since(started).toMillis();
        chat.logPerformance("Action execution: " + proposed.command(), duration);

        AIAction action = outcome.action();
        // The guard compares RESULTS, not just command names, so this is what lets it tell "read the
        // same file twice, unchanged" (a loop) apart from "read, edit, read again" (progress).
        context.getLoopGuard().observe(proposed.command(), proposed.arguments(),
                                       outcome.success() ? ActionLoopGuard.Result.SUCCEEDED
                                                         : ActionLoopGuard.Result.FAILED,
                                       context.getLastCommandOutput());
        return outcome.success() ? succeeded(context, action, duration) : failed(context, action);
    }

    /** An action the loop guard refused: skipped with guidance, or the end of a stuck run. */
    private StepResult refusedAsRepeated(ChatContext context, ActionLoopGuard.Decision decision) {
        ActionLoopGuard guard = context.getLoopGuard();
        chat.logWarning("Loop detection", decision.getReason());
        guard.recordBlocked();
        if (guard.isStuck()) {
            String message = "Stopping: " + guard.consecutiveBlocks()
                    + " proposed actions in a row made no progress (" + decision.getReason() + ")";
            chat.logWarning("Loop detection", message);
            OutputFormatter.printError(message);
            OutputFormatter.printInfo(
                    "Nothing further was executed. Re-run with a more specific request, "
                    + "or check the last command output above for what blocked progress.");
            return StepResult.failure(message, context.toMap());
        }
        OutputFormatter.printWarning("Skipping repeated action: " + decision.getReason());
        context.setStep("next_step");
        return StepResult.continuing("Skipped a repeated action: " + decision.getReason(),
                              context.toMap(), decision.getGuidance())
                .addressedToModel();
    }

    /** Records the action's signature for loop detection. */
    private void track(AIAction action, ChatContext context) {
        String signature = action.command() + ":" + String.join(",", action.arguments());
        context.recordAction(signature, MAX_ACTION_HISTORY_SIZE);
        chat.logDebug("Action Tracking", String.format("Tracked action: %s (history size: %d)",
                signature, context.getActionHistory().size()));
    }

    /**
     * Runs the action and records its outcome on screen and in the context.
     *
     * @return what it came to
     */
    private ActionOutcome execute(AIAction action, ChatContext context) {
        ActionOutcome result = run.run(action, context, chat.registry());
        // Emitted here, after the run has restored this thread's output, so the record reaches the
        // console rather than the captured buffer.
        printRecord(result.action(), context, result);

        context.setLastCommandOutput(result.output());
        if (!result.success()) {
            // The error is kept apart from the output so the failure step can say what went wrong.
            context.setLastCommandError(result.output());
            context.setLastErrorType(result.errorType());
            context.setLastErrorDetails(result.errorDetails());
        }
        return result;
    }

    /**
     * The ordered record of what ran: which step this was, whether it worked, and how much it
     * produced.
     *
     * <p>When output is hidden the record sits right under the announcement that named the command,
     * so it carries only the outcome; when output is visible the whole of it stands between them, and
     * the record restates what it is reporting on.</p>
     *
     * <p>A step that worked says so behind the click: its position and output size are bookkeeping.
     * A step that FAILED stays on screen, because that column is the whole reason the record is
     * marked as a status.</p>
     */
    private static void printRecord(AIAction action, ChatContext context,
                                    ActionOutcome result) {
        CommandOutputVisibility.Step step = new CommandOutputVisibility.Step(
                context.getActionHistory().size(), action.command(), action.argumentLine(),
                result.success(), result.output());
        String record = CommandOutputVisibility.isVisible()
                ? CommandOutputVisibility.summarize(step)
                : CommandOutputVisibility.summarizeOutcome(step);
        if (result.success()) {
            CollapsedOutput.hiding(() -> OutputFormatter.printSuccess(record));
        } else {
            OutputFormatter.printWarning(record);
        }
    }

    /**
     * A failed action, put to the model with what went wrong.
     *
     * <p>The error text and the captured output are the same string on a failure, so only one of
     * them is included. The step's output is what the console shows, so it carries the reason, and
     * not the invocation: {@link ChatActions#announce} named that immediately above.</p>
     */
    private StepResult failed(ChatContext context, AIAction action) {
        chat.logWarning("Action execution", "Action failed: " + ChatActions.describe(action));
        context.setFailedAction(action);
        context.setStep("handle_failure");

        String diagnosis = ChatActions.firstNonBlank(context.getLastCommandError(),
                                                     context.getLastCommandOutput());
        StringBuilder prompt = new StringBuilder();
        prompt.append("The action '").append(ChatActions.describe(action)).append("' failed.\n\n");
        prompt.append("Command: ").append(action.command()).append(" ")
              .append(action.argumentLine()).append("\n");
        if (diagnosis != null) {
            prompt.append("Error: ").append(diagnosis).append("\n");
        }
        prompt.append(FAILURE_CHOICES);

        String shown = diagnosis == null ? "Action failed" : "Action failed: " + diagnosis.strip();
        return StepResult.continuing(shown, context.toMap(), prompt.toString()).addressedToModel();
    }

    /** An action that worked, put to the model with what it printed. */
    private StepResult succeeded(ChatContext context, AIAction action, long duration) {
        chat.logStep("Action completed successfully", String.format(
                "Command: %s completed in %dms", action.command(), duration));
        context.setActionRetryCount(0);
        context.setStep("next_step");

        String  commandDesc = action.command() + " " + action.argumentLine();
        String  captured    = context.getLastCommandOutput();
        boolean hasOutput   = captured != null && !captured.trim().isEmpty();

        String shown  = "Command executed: " + commandDesc
                        + (hasOutput ? "\n\nCommand Output:\n" + captured : "");
        String prompt = "I just executed '" + commandDesc + "'"
                        + (hasOutput ? " and here are the results:\n\n" + captured + "\n\n"
                                     : " (no output produced). ")
                        + "Based on these results, determine the next step for the request: '"
                        + context.getUserRequest() + "'.\n" + WHAT_NEXT;
        return StepResult.continuing(shown, context.toMap(), prompt).addressedToModel();
    }
}
