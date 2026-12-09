package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.parsing.AIAction;
import com.eonmux.cadetcoder.security.Safeguards;
import com.eonmux.cadetcoder.security.SecretRedactor;
import com.eonmux.cadetcoder.ui.CapturedRun;
import com.eonmux.cadetcoder.ui.CommandOutputVisibility;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.ProgramOutput;
import com.eonmux.cadetcoder.util.ExitCode;
import com.eonmux.cadetcoder.util.FailureReason;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Optional;

/**
 * Running one action the model proposed, and bringing back what it did.
 *
 * <h2>Why the output is captured rather than simply printed</h2>
 *
 * <p>A command's output is the model's evidence for its next step, so it has to be collected
 * whatever the console is showing. Whether any of it is echoed to the terminal is a separate,
 * purely presentational decision, because an agentic turn runs many commands and printing every
 * one's raw output buries the reasoning and the result.</p>
 *
 * <p>It is collected through {@link CapturedRun}, which is per thread, rather than by replacing
 * {@code System.out} for the process. Two things turn on that. A worker pool runs eight of these at
 * once, and a save-and-restore pair on a process-global leaves one dispatch restoring another's
 * buffer. And every "can a person be asked?" check in the application reads
 * {@code OutputCapture.isCapturing()}: with the streams swapped instead, those checks all answered
 * yes while the question was written into the swallowed buffer, so a nested {@code edit} put a bare
 * {@code &gt;&gt;&gt;} on the shell and waited forever for an answer to a question nobody saw.</p>
 *
 * <h2>Why the proposed action is never rewritten</h2>
 *
 * <p>Path substitution rewrites arguments. The proposed action is what the loop guard hashes to
 * recognise repetition, so rewriting it would let a recorded signature drift from the action that
 * was actually proposed, and repetition would stop being visible. Every repair here makes a new
 * action instead.</p>
 *
 * <p>Thread-safe as far as this class goes: it holds no state of its own between runs.</p>
 */
final class ActionRun {

    private final LoggingCommandSupport log;
    private final ActionPaths           paths;
    /** The run's safety policy, which an action's paths and shell commands are put to. */
    private final Safeguards            safeguards;

    /**
     * @param log        where to record what ran, what it produced, and why anything was refused
     * @param paths      what repairs the paths in an action and remembers the ones that worked
     * @param safeguards the run's safety policy, which an action's paths and shell commands are
     *                   put to
     */
    ActionRun(LoggingCommandSupport log, ActionPaths paths, Safeguards safeguards) {
        this.log        = log;
        this.paths      = paths;
        this.safeguards = safeguards;
    }

    /**
     * Runs an action and reports what came of it.
     *
     * @param proposed the action as the model proposed it; never modified
     * @param context  the conversation, for the files this action proves exist
     * @param registry what actually dispatches the command
     * @return what it came to, naming the action as it was put to its command: with its paths
     *         repaired, so the model is told what really ran
     */
    ActionOutcome run(AIAction proposed, ChatContext context, CommandRegistry registry) {
        AIAction action = proposed;
        try {
            ActionOutcome refusal = screened(action);
            if (refusal != null) {
                return refusal;
            }
            action = paths.substituteFoundPaths(action, context);
            return checkedAndDispatched(action, context, registry);
        } catch (RuntimeException e) {
            // The boundary of one model-proposed command: whatever it throws is reported to the
            // model as a failed action rather than ending the run.
            return failed(action, e);
        }
    }

    /** Puts an action whose paths are repaired to the path and shell checks, then runs it. */
    private ActionOutcome checkedAndDispatched(AIAction action, ChatContext context,
                                               CommandRegistry registry) {
        PathCheck path = screenedPaths(action);
        if (path.refusal() != null) {
            return path.refusal();
        }
        ActionOutcome shellRefusal = screenedShellCommand(action);
        if (shellRefusal != null) {
            return shellRefusal;
        }
        return path.access().running(() -> dispatch(action, context, registry));
    }

    /**
     * Everything about an action's form that can refuse it before it runs.
     *
     * @return why it was refused, or {@code null} when it may proceed
     */
    private ActionOutcome screened(AIAction action) {
        String command = action.command();
        if (command == null || command.isEmpty()) {
            return refused(action, "Error: Command cannot be empty", "Command Validation",
                           new ActionFailureKind(ActionOutcome.VALIDATION, "empty_command"));
        }
        if (!argumentsAreUsable(action)) {
            return refused(action, "Error: Invalid or missing arguments for command: " + command,
                           "Command Validation",
                           new ActionFailureKind(ActionOutcome.VALIDATION,
                                                 "invalid_arguments_for_" + command));
        }
        return null;
    }

    /**
     * The path arguments, if this command has any, checked, and the person asked about the ones
     * the file rules refuse; see {@link FileQuestion}.
     *
     * <p>Only the arguments that actually ARE paths are checked, per {@link PathArgument} -- never
     * argv[0] of every "file operation". {@code grep}'s and {@code glob}'s argv[0] is a PATTERN, and
     * a gate over every argv[0] would test a regex for existence ("File not found:
     * SessionStore").</p>
     *
     * <h2>Why the path is not rewritten</h2>
     *
     * <p>A path that passes the access check reaches the command as it was written. "Sanitising" it
     * afterwards -- deleting every {@code ..} and normalizing the rest -- would add no protection,
     * because the access check already refuses traversal. It would only change which file was meant
     * -- {@code a..b.txt} would become {@code ab.txt} -- and {@code .} would normalize to an empty
     * path, so {@code ls .} would reach {@code ls} as {@code ls ""}.</p>
     */
    private PathCheck screenedPaths(AIAction action) {
        String[]            arguments = action.arguments();
        FileQuestion.Answer answer    = new FileQuestion(safeguards).put(action.command(), arguments,
                                                                         log);
        if (answer.refused()) {
            return PathCheck.refusing(refused(action, answer.refusal(), "Security Validation",
                    new ActionFailureKind(ActionOutcome.SECURITY, answer.declined()
                                                                  ? "file_access_declined"
                                                                  : "file_access_denied")));
        }
        if ("read".equals(action.command()) && arguments.length > 0) {
            ActionOutcome unreadable = unreadable(action, arguments[0]);
            if (unreadable != null) {
                return PathCheck.refusing(unreadable);
            }
        }
        return new PathCheck(null, answer);
    }

    /** Why the file a {@code read} names cannot be read, or {@code null} when it can. */
    private ActionOutcome unreadable(AIAction action, String first) {
        Path path = Paths.get(first);
        if (!Files.exists(path)) {
            return refused(action, "Error: File not found: " + first, "File Operation",
                    new ActionFailureKind(ActionOutcome.FILE_NOT_FOUND, "file_not_found"));
        }
        if (!Files.isReadable(path)) {
            return refused(action, "Error: Permission denied reading file: " + first,
                    "File Operation",
                    new ActionFailureKind(ActionOutcome.PERMISSION, "file_not_readable"));
        }
        return null;
    }

    /**
     * What the path check decided.
     *
     * @param refusal why the action may not run, or {@code null} when it may
     * @param access  what the person allowed; {@code null} with a refusal
     */
    private record PathCheck(ActionOutcome refusal, FileQuestion.Answer access) {

        static PathCheck refusing(ActionOutcome refusal) {
            return new PathCheck(refusal, null);
        }
    }

    /** The refusal of an action whose shell command the policy refuses; see {@link ActionShellScreen}. */
    private ActionOutcome screenedShellCommand(AIAction action) {
        return ActionShellScreen.refusalOf(action, safeguards)
                .map(reason -> refused(action, "Error: Command execution not allowed: " + reason,
                                       "Security Validation",
                                       new ActionFailureKind(ActionOutcome.SECURITY,
                                                             "command_execution_denied")))
                .orElse(null);
    }

    /** One refusal of an action, said the same way to the log and to the model. */
    private ActionOutcome refused(AIAction action, String message, String operation,
                                  ActionFailureKind kind) {
        log.logWarning(operation, message);
        return ActionOutcome.failed(action, message, kind);
    }

    /**
     * Dispatches the command with this thread's output collected rather than printed.
     *
     * <h2>Why an unknown verb is not forwarded to chat</h2>
     *
     * <p>The registry's fallback exists for the person at the terminal: a line that names no
     * command is something they meant to say, so it goes to the model. An action block is not that.
     * A verb the registry does not know, proposed by a model already inside a loop, was handed to
     * {@code chat} -- a second model loop inside the first, which is exactly what
     * {@link ModelDispatch#STARTS_A_LOOP} refuses when a model asks for it by name. The model is
     * told the command does not exist instead, which is a thing it can act on.</p>
     */
    private ActionOutcome dispatch(AIAction action, ChatContext context,
                                   CommandRegistry registry) {
        CapturedRun.Result run = CapturedRun.of(() -> ModelDispatch.run(action.command(),
                () -> registry.executeRegistered(action.command(), action.arguments())));

        String captured = run.output();

        // A console setting, not a data-flow one: the model is given the captured text either way.
        if (CommandOutputVisibility.isVisible() && !captured.isEmpty()) {
            ProgramOutput.println(captured.stripTrailing());
        }

        record(action, run.exitCode(), captured);

        if (run.exitCode() == 0) {
            paths.trackFoundFiles(action, context);
            return ActionOutcome.succeeded(action, CommandOutputBudget.forPrompt(captured));
        }
        return failedRun(action, run.exitCode(), captured);
    }

    /**
     * A command that ran and returned something other than success.
     *
     * <p>An interrupt is said to be one. Reported as an ordinary failure, it came back to the model
     * as an action to retry, skip or work around -- so a run the user had just interrupted spent its
     * next step deciding how to get around the interruption.</p>
     */
    private static ActionOutcome failedRun(AIAction action, int exitCode, String captured) {
        if (exitCode == ExitCode.INTERRUPTED) {
            return ActionOutcome.failed(action,
                    CommandOutputBudget.forPrompt(captured)
                    + System.lineSeparator()
                    + "This was stopped by the person running CadetCoder, not by a fault. Do not "
                    + "retry it or work around it.",
                    new ActionFailureKind(ActionOutcome.EXECUTION, "interrupted_by_user"));
        }
        return ActionOutcome.failed(action, CommandOutputBudget.forPrompt(captured),
                new ActionFailureKind(ActionOutcome.EXECUTION, "non_zero_exit_code_" + exitCode));
    }

    /**
     * The full record of what ran, for the debug log.
     *
     * <p>The action's stated reason is NOT printed to the console here: this runs inside the capture
     * window, so it would land in the buffer that has already been snapshotted and reach neither the
     * console nor the model. {@link ChatActions#announce} states it before the command runs, which is
     * where it is useful.</p>
     */
    private void record(AIAction action, int exitCode, String captured) {
        log.logDebug("Command Output", String.format("COMMAND: %s",
                action.command() + " " + String.join(" ", action.arguments())));
        log.logDebug("Command Output", String.format("EXIT_CODE: %d", exitCode));
        log.logDebug("Command Output", String.format("REASON: %s", action.explanation()));
        if (captured.isEmpty()) {
            log.logDebug("Command Output", "OUTPUT: <no output>");
            return;
        }
        log.logDebug("Command Output",
                String.format("OUTPUT_LENGTH: %d characters", captured.length()));
        log.logDebug("Command Output", "=== COMMAND OUTPUT START ===");
        log.logDebug("Command Output", captured);
        log.logDebug("Command Output", "=== COMMAND OUTPUT END ===");
    }

    /**
     * The outcome of an action that threw, classified by what was thrown; see
     * {@link ActionFailureKind}.
     */
    private ActionOutcome failed(AIAction action, RuntimeException e) {
        ActionFailureKind kind = ActionFailureKind.of(e);

        log.logDebug("Command Output", String.format("COMMAND: %s",
                action.command() + " " + String.join(" ", action.arguments())));
        log.logDebug("Command Output", "STATUS: EXCEPTION");
        log.logDebug("Command Output", String.format("REASON: %s", action.explanation()));
        log.logDebug("Command Output", String.format("ERROR_TYPE: %s", kind.errorType()));
        log.logDebug("Command Output", String.format("ERROR_DETAILS: %s", kind.errorDetails()));
        log.logDebug("Command Output", String.format("ERROR: %s", e.getMessage()));
        log.logDebug("Command Output", "OUTPUT: <exception occurred during execution>");

        OutputFormatter.printError("Failed to execute " + action.command() + ": "
                                   + FailureReason.of(e));
        // Masked, because this is the one copy of the message that is not. The console copy above
        // goes through the formatter and the debug copy through the logger, both of which redact;
        // this one is written straight into the transcript the model reads and sends back, and a
        // provider's 401 body or a failing command's message is exactly where a key turns up.
        return ActionOutcome.failed(action, SecretRedactor.redact("Error: " + e.getMessage()),
                                    kind);
    }

    /**
     * Whether an action carries the arguments its command needs; see {@link ActionArgumentRules}.
     *
     * @param action the action to judge
     * @return {@code true} when the command can be dispatched as written
     */
    boolean argumentsAreUsable(AIAction action) {
        if (action == null || action.command() == null || action.command().isEmpty()) {
            return false;
        }
        Optional<String> problem = ActionArgumentRules.problemWith(action.command(),
                                                                   action.arguments());
        problem.ifPresent(this::complain);
        return problem.isEmpty();
    }

    /** Says why the arguments will not do. */
    private void complain(String why) {
        log.logWarning("Command Validation", why);
    }
}
