package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.commands.CommandRegistry.Command;
import com.eonmux.cadetcoder.commands.CommandRegistry.InterruptibleCommand;
import com.eonmux.cadetcoder.error.FailureReporter;
import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.logging.SessionLogger;
import com.eonmux.cadetcoder.security.SecretRedactor;
import com.eonmux.cadetcoder.util.Ticker;

import java.util.Objects;

/**
 * Runs one command, recording its start, its end and its exit code in the debug and session logs.
 *
 * <p>This is the boundary every command is run through: whatever a command throws is recorded and
 * reported here, once, and becomes exit code 1, so one failed command never takes the session down
 * with it.</p>
 *
 * <p>Thread-safe: it holds only its collaborators, and each run keeps its state on its own
 * stack.</p>
 */
final class CommandRun {

    /** Where log entries say they came from. */
    private static final String SOURCE = "CommandRegistry";

    private final FailureReporter failures;
    private final QueuedMessages  queued;
    /** What the time a command ran for is measured on. */
    private final Ticker          ticker;

    /**
     * @param failures tells the person about a failure that escaped a command
     * @param queued   the lines the person queues in the shell; a command handed to a thread of its
     *                 own takes them over there
     * @param ticker   what the time a command ran for is measured on
     */
    CommandRun(FailureReporter failures, QueuedMessages queued, Ticker ticker) {
        this.failures = Objects.requireNonNull(failures, "failures");
        this.queued   = Objects.requireNonNull(queued, "queued");
        this.ticker   = Objects.requireNonNull(ticker, "ticker");
    }

    /**
     * Runs {@code command} and records how it ended.
     *
     * <p>The arguments are logged with secrets masked, so a misused {@code login <provider>
     * <apikey>} never puts the key in the debug or session log; the key is only ever read at a
     * prompt.</p>
     *
     * @return the command's exit code, or 1 when it threw
     */
    int run(String name, Command command, String[] args) {
        String[] loggableArgs = SecretRedactor.redactArguments(name, args);
        DebugLogger.getInstance().logCommand(name, loggableArgs);
        SessionLogger.getInstance().logCommandStart(name, loggableArgs);

        long startTime = ticker.nanos();
        try {
            int exitCode = command instanceof InterruptibleCommand interruptible
                           ? InterruptibleRun.execute(interruptible, args, queued)
                           : command.execute(args);
            recordEnd(name, exitCode, ticker.since(startTime).toMillis());
            return exitCode;
        } catch (RuntimeException e) {
            return reportFailure(name, e, ticker.since(startTime).toMillis());
        }
    }

    private static void recordEnd(String name, int exitCode, long duration) {
        DebugLogger.getInstance().logResponse(name, exitCode, duration);
        SessionLogger.getInstance().logCommandEnd(name, exitCode, duration);
    }

    private int reportFailure(String name, RuntimeException e, long duration) {
        recordEnd(name, 1, duration);
        DebugLogger.getInstance().error(SOURCE, "Command execution failed: " + name, e);
        SessionLogger.getInstance().logError(SOURCE, "Command execution failed: " + name, e);
        failures.handleException(reportedFailure(e));
        return 1;
    }

    /**
     * The failure the person reads. A command that ran on its own thread arrives wrapped in a
     * {@link CommandFailedException}; the wrapper only carries the failure back to this thread, so
     * the failure inside it is what is told.
     */
    private static Exception reportedFailure(RuntimeException e) {
        if (e instanceof CommandFailedException && e.getCause() instanceof Exception cause) {
            return cause;
        }
        return e;
    }
}
