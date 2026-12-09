package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.commands.CommandRegistry.InterruptibleCommand;
import com.eonmux.cadetcoder.commands.CommandRegistry.InterruptionContext;

import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.ExitCode;
import com.eonmux.cadetcoder.util.InterruptSignal;

import java.util.concurrent.TimeUnit;

/**
 * Runs an interruptible command on its own thread and watches for the user asking it to stop.
 *
 * <p>The decision it makes is about a command and a signal, not about a registry, and it has to be
 * exercisable from a thread that has never been near the shell -- which is exactly the case a
 * decision tied to the shell gets wrong.</p>
 *
 * <p>Thread-safe: it holds no state; each run has its own context and its own thread.</p>
 */
final class InterruptibleRun {

    /**
     * How long an interrupted command is given to stop before the user is told it has not.
     *
     * <p>A command that polls the interruption context notices within one poll of its own; this is
     * long enough for several, and short enough that a command which ignores interruption entirely
     * does not hold the prompt.</p>
     */
    private static final long INTERRUPT_GRACE_MILLIS = 2000L;

    /** How often the watcher looks for a request to stop. */
    private static final long POLL_MILLIS = 100L;

    private InterruptibleRun() {
    }

    /**
     * Runs a command on its own thread and watches for the user asking it to stop.
     *
     * @param command the command to run
     * @param args    its arguments
     * @param queued  the person's queued lines, taken over by the command's thread
     * @return the command's exit code, or {@link ExitCode#INTERRUPTED} if the user interrupted it
     * @throws CommandFailedException when the command threw
     */
    static int execute(InterruptibleCommand command, String[] args, QueuedMessages queued) {
        InterruptionContext context = new InterruptionContext();
        command.setInterruptionContext(context);

        // The command's thread is still the caller's work: see ThreadHandover for what would
        // otherwise be left behind at this line.
        Thread commandThread = new Thread(ThreadHandover.carrying(queued,
                () -> runRecording(command, args, context)));
        commandThread.setDaemon(true);
        commandThread.start();

        if (!awaitCompletion(context, commandThread)) {
            return ExitCode.INTERRUPTED;
        }
        if (context.hasException()) {
            throw new CommandFailedException(context.getException());
        }
        return context.getExitCode();
    }

    /**
     * The command thread's body: runs the command and records how it ended.
     *
     * <p>This is the thread's entry point, so whatever the command throws is caught here and handed
     * to the waiting caller, which reports it on its own thread.</p>
     */
    private static void runRecording(InterruptibleCommand command, String[] args, InterruptionContext context) {
        try {
            context.setExitCode(command.execute(args));
        } catch (RuntimeException e) {
            context.setException(e);
        } finally {
            context.setCompleted(true);
        }
    }

    /**
     * Waits for the command to finish, stopping it if the user asks.
     *
     * @return {@code true} when it finished by itself, {@code false} when it was interrupted
     */
    private static boolean awaitCompletion(InterruptionContext context, Thread commandThread) {
        while (!context.isCompleted()) {
            if (InterruptSignal.isRequested()) {
                stop(context, commandThread);
                return false;
            }
            try {
                Thread.sleep(POLL_MILLIS);
            } catch (InterruptedException e) {
                stop(context, commandThread);
                // sleep() consumed this thread's interrupt; hand it back rather than swallowing it.
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    /** Asks the command to stop, waits a while for it, and says what came of it. */
    private static void stop(InterruptionContext context, Thread commandThread) {
        context.setInterrupted(true);
        commandThread.interrupt();
        if (awaitStop(commandThread, INTERRUPT_GRACE_MILLIS)) {
            OutputFormatter.printWarning("Command interrupted by user request");
        } else {
            OutputFormatter.printWarning("Command interrupted, but it has not stopped yet and is "
                    + "still running in the background. Press Ctrl+Q to quit if it will not stop.");
        }
    }

    /**
     * Waits for an interrupted command's thread to actually finish.
     *
     * <p>{@link Thread#interrupt()} sets a flag; it does not stop a directory walk, a read on a
     * process pipe, or a request in flight. Returning the moment the flag was set told the shell
     * the command was over while it was still writing output and still holding the singleton
     * {@code Command} instance the next line would reuse.</p>
     *
     * <p>Bounded, because a thread that will not stop cannot be made to from inside the JVM. When
     * the grace is spent the caller says so rather than hanging the shell on a command it cannot
     * end.</p>
     *
     * @param commandThread the thread running the command
     * @param graceMillis   how long to wait before giving up
     * @return whether the thread finished within the grace period
     */
    static boolean awaitStop(Thread commandThread, long graceMillis) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(graceMillis);
        while (commandThread.isAlive()) {
            long remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
            if (remaining <= 0) {
                return false;
            }
            try {
                commandThread.join(remaining);
            } catch (InterruptedException e) {
                // Hand this thread's own interrupt back to whoever is above us and answer with
                // what is actually true right now.
                Thread.currentThread().interrupt();
                return !commandThread.isAlive();
            }
        }
        return true;
    }
}
