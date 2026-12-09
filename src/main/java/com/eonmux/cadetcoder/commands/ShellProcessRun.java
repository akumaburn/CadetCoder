package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.security.SecretRedactor;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.ProgramOutput;
import com.eonmux.cadetcoder.util.ExitCode;
import com.eonmux.cadetcoder.util.Ticker;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;

/**
 * One shell command line run as a process: started, waited for within its timeout, and reported.
 *
 * <p>The screening and confirmation that decide whether the line may run at all are
 * {@link CommandGate}'s, and happen before this is reached. What is here is what happens once it
 * may: the process, the thread that reads what it prints, and the ending -- finished, timed out, or
 * taken back -- each reported once.</p>
 *
 * <p>Thread-safety: an instance may be shared, because every run keeps its own state; one run
 * spans two threads, the caller's and the output reader's, which share only a
 * {@link StringBuffer}.</p>
 */
final class ShellProcessRun {

    private static final int MAX_OUTPUT_CHARS = 30_000;

    /**
     * How long the output reader is given to reach end-of-file once the process has exited.
     *
     * <p>Normally it needs none of this: the pipe closes with the process and whatever is still
     * buffered is read at once. The grace is for the case where it does not close, because a
     * child the command left running inherited the write end -- there the reader will never
     * finish, and what it has captured by now is all there is going to be.</p>
     */
    private static final int OUTPUT_DRAIN_GRACE_MS = 500;

    /** The exit code the shell gives a program it could not find. */
    private static final int COMMAND_NOT_FOUND = 127;

    private final LoggingCommandSupport log;
    private final BooleanSupplier       interrupted;
    private final CommandRegistry       registry;
    /** What the time a process ran for is measured on. */
    private final Ticker                ticker;

    /**
     * @param log         where the run narrates itself
     * @param interrupted whether the person has asked for the command to stop
     * @param registry    the commands of this tool, to recognise one given to the shell as a
     *                    program
     * @param ticker      what the time a process ran for is measured on
     */
    ShellProcessRun(LoggingCommandSupport log, BooleanSupplier interrupted, CommandRegistry registry,
                    Ticker ticker) {
        this.log         = log;
        this.interrupted = interrupted;
        this.registry    = registry;
        this.ticker      = ticker;
    }

    /**
     * The pieces of one started process that its ending has to deal with.
     *
     * @param command      the command line, for the log
     * @param process      the running process
     * @param capture      the output reader's task
     * @param output       what it has printed so far
     * @param startedNanos the ticker's reading when it was started
     */
    private record Running(String command, Process process, Future<?> capture,
                           StringBuffer output, long startedNanos) {

        /** Stops the reader and the process, for an ending that does not wait for either. */
        void abandon() {
            capture.cancel(true);
            process.destroyForcibly();
        }
    }

    /**
     * Runs the command and reports how it ended.
     *
     * @param command   the shell command line
     * @param timeoutMs how long it may take
     * @return its exit code, {@code 1} when it timed out, or {@link ExitCode#INTERRUPTED}
     * @throws IOException if the process cannot be started
     */
    int run(String command, int timeoutMs) throws IOException {
        log.logStep("Creating process", String.format("bash -c \"%s\"", command));
        long    processStartTime = ticker.nanos();
        Process process          = startedProcess(command);

        // StringBuffer, not StringBuilder: the reader task appends on the executor's thread
        // while THIS thread reads output.toString() on the timeout and interrupt paths, which
        // is exactly when a partial transcript is wanted. An unsynchronised builder read
        // mid-append can return torn text or throw out of the copy, and it would do so only on
        // the failure paths -- the ones with the least chance of being noticed.
        StringBuffer output = new StringBuffer();

        log.logStep("Process started", "PID available, starting output capture");

        ExecutorService executor = Executors.newSingleThreadExecutor(ShellProcessRun::outputReaderThread);
        // A Callable, not a Runnable: reading can fail, and a Runnable would have to swallow
        // the failure on the reader's own thread instead of reporting it where the transcript
        // is assembled.
        Future<?> capture = executor.submit(() -> {
            captureOutput(process, output);
            return null;
        });
        return ended(new Running(command, process, capture, output, processStartTime),
                     executor, timeoutMs);
    }

    /** @return how many milliseconds the process has run for */
    private long elapsedMs(Running running) {
        return ticker.since(running.startedNanos()).toMillis();
    }

    /**
     * Starts {@code bash -c <command>} in the working directory, with its errors in its output.
     *
     * @param command the shell command line
     * @return the running process
     * @throws IOException if the process cannot be started
     */
    private static Process startedProcess(String command) throws IOException {
        ProcessBuilder pb = new ProcessBuilder("bash", "-c", command);
        pb.redirectErrorStream(true);
        pb.directory(new File(System.getProperty("user.dir")));
        return pb.start();
    }

    /**
     * Waits for a started process to end, and leaves neither it nor its reader behind.
     *
     * @param running   the process and what it has printed
     * @param executor  the executor the output reader runs on
     * @param timeoutMs how long it may take
     * @return the exit code
     */
    private int ended(Running running, ExecutorService executor, int timeoutMs) {
        Process process = running.process();
        try {
            return awaitEnding(running, timeoutMs);
        } catch (InterruptedException e) {
            return handleInterruption(running);
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
            // shutdownNow rather than shutdown: the reader may be parked on a pipe that an
            // orphaned child still holds, and shutdown() leaves the executor waiting for a task
            // that will never finish.
            executor.shutdownNow();
        }
    }

    /** Waits for the process to end, to be taken back, or to run out of time. */
    private int awaitEnding(Running running, int timeoutMs) throws InterruptedException {
        // Check for interruption before waiting for process completion
        if (interrupted.getAsBoolean()) {
            return reportTakenBack(running);
        }

        // Waited on the PROCESS, not on its output. The two do not end together: a child
        // the command leaves running inherits its stdout and holds the write end of that
        // pipe open, so the pipe reaches end-of-file only when that child stops. Waiting
        // on the pipe therefore waited on the child -- `bash ./start-dev`, where the script
        // starts a server and returns, was reported as a timeout with its output thrown
        // away, two minutes after it had in fact succeeded.
        if (!running.process().waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
            return reportTimeout(running, timeoutMs);
        }
        awaitCapturedOutput(running.capture());
        return reportFinished(running);
    }

    /** Reports a process that ended by itself, with what it printed and how it exited. */
    private int reportFinished(Running running) {
        int  exitCode        = running.process().exitValue();
        long processDuration = elapsedMs(running);

        log.logPerformance("Process execution", processDuration);
        log.logDataProcessing("Command output", "lines",
                              running.output().toString().split("\n").length, processDuration);

        // Masked here rather than where it is printed, because this text has two
        // destinations and only one of them redacts. An agent's run goes through
        // CapturedRun, which masks the whole capture; the interactive route goes to the
        // terminal and from there into the saved transcript, so `bash printenv` wrote every
        // exported credential into session.json while the same key typed at the prompt was
        // masked. The debug log below is written from the same string for the same reason.
        String fullOutput = SecretRedactor.redact(running.output().toString());
        log.logDebug("Command execution", String.format("COMMAND: %s", running.command()));
        log.logDebug("Command execution", String.format("EXIT_CODE: %d", exitCode));
        log.logDebug("Command execution", String.format("DURATION: %dms", processDuration));
        showOutput(fullOutput);
        reportExitCode(running.command(), exitCode, processDuration);
        return exitCode;
    }

    /** Prints what a finished command printed, and writes it to the debug log. */
    private void showOutput(String fullOutput) {
        if (fullOutput.length() > 0) {
            log.logDebug("Command execution", String.format("OUTPUT_LENGTH: %d characters", fullOutput.length()));
            log.logDebug("Command execution", "=== COMMAND OUTPUT START ===");
            log.logDebug("Command execution", fullOutput);
            log.logDebug("Command execution", "=== COMMAND OUTPUT END ===");
            ProgramOutput.print(fullOutput);
        } else {
            log.logDebug("Command execution", "OUTPUT: <no output>");
        }
    }

    /** Says whether the command succeeded, and what a failure might have meant. */
    private void reportExitCode(String command, int exitCode, long processDuration) {
        if (exitCode == 0) {
            log.logStep("Command completed successfully", String.format("Exit code: %d, Duration: %dms", exitCode, processDuration));
            OutputFormatter.printSuccess("Command completed successfully");
            return;
        }
        log.logWarning("Command execution", String.format("Command failed with exit code: %d after %dms", exitCode, processDuration));
        OutputFormatter.printError("Command failed with exit code: " + exitCode);
        pointAtTheAction(command, exitCode);
    }

    /**
     * Says so when the program the shell could not find is one of this tool's commands.
     *
     * <p>A model ran {@code bash job list}, read "job: command not found", and spent its next
     * request on working out that {@code job} is a command of this tool, run as an action of its
     * own.</p>
     *
     * @param command  the command line that was run
     * @param exitCode what it exited with; 127 is the shell's "command not found"
     */
    private void pointAtTheAction(String command, int exitCode) {
        if (exitCode != COMMAND_NOT_FOUND || command == null || command.isBlank()) {
            return;
        }
        String program = command.strip().split("\\s+", 2)[0];
        if (!program.equals("bash") && registry.getCommand(program) != null) {
            OutputFormatter.printInfo("'" + program + "' is a CadetCoder command, not a program the "
                                      + "shell can run: give it as an action of its own, with "
                                      + "COMMAND: " + program + ".");
        }
    }

    /**
     * Makes the thread that reads one command's output, and lets the program leave it behind.
     *
     * <p>A daemon, because it may never return. It reads a pipe that a child the command left
     * running can hold open for as long as it likes, and a blocked read on such a pipe cannot be
     * taken back: killing the process does not end it, closing the stream does not end it, and
     * interrupting the thread does not end it. The default factory makes non-daemon threads, and
     * one of those in this position kept the whole session from exiting until the background child
     * it was waiting on happened to stop.</p>
     *
     * @param task the reading to do
     * @return the thread to do it on
     */
    private static Thread outputReaderThread(Runnable task) {
        Thread thread = new Thread(task, "cadet-bash-output");
        thread.setDaemon(true);
        return thread;
    }

    /**
     * Copies a process's output into {@code output} until the pipe reaches end-of-file.
     *
     * <p>The output only. The exit code is the caller's to collect, because the two do not become
     * available at the same moment -- see {@link #outputReaderThread}.</p>
     *
     * @param process the running process
     * @param output  where to accumulate what it prints
     * @throws IOException if the output cannot be read
     */
    private static void captureOutput(Process process, StringBuffer output) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            int    charCount = 0;
            // What is METERED has to be what is KEPT. The buffer receives the line and a separator;
            // a meter that advances by the line alone lets a cap of 30,000 deliver 38,000 on
            // ordinary output and 60,000 on one-character lines -- and on output that is all empty
            // lines it never advances at all, so `bash "yes ''"` grows the buffer without bound
            // for the whole timeout, which is the one input the cap exists for.
            int    perLine   = System.lineSeparator().length();
            while ((line = reader.readLine()) != null) {
                if (charCount + line.length() + perLine > MAX_OUTPUT_CHARS) {
                    output.append(System.lineSeparator()).append("... (output truncated)");
                    drain(reader);
                    return;
                }
                output.append(line).append(System.lineSeparator());
                charCount += line.length() + perLine;
            }
        }
    }

    /**
     * Reads and discards the rest of the output, so the child process does not block on a full
     * stdout pipe and can exit.
     */
    private static void drain(BufferedReader reader) throws IOException {
        String discarded = reader.readLine();
        while (discarded != null) {
            discarded = reader.readLine();
        }
    }

    /**
     * Waits, briefly, for everything the process wrote to have been captured.
     *
     * <p>Normally instant: the pipe closes with the process and what is still buffered is read at
     * once. The wait is bounded for the case where it does not close, which is the same case
     * {@link #outputReaderThread} exists for.</p>
     *
     * @param capture the output reader's task
     */
    private void awaitCapturedOutput(Future<?> capture) {
        try {
            capture.get(OUTPUT_DRAIN_GRACE_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            log.logStep("Output capture", "the process exited with its output pipe still held open");
        } catch (ExecutionException e) {
            // Said out loud rather than dropped: the transcript below is short by whatever the read
            // failed to deliver, and a transcript that is quietly incomplete cannot be told apart
            // from a command that printed less.
            Throwable cause = e.getCause() == null ? e : e.getCause();
            log.logErrorQuietly("Output capture", "Failed to read all command output", e);
            OutputFormatter.printWarning("Some command output could not be read: " + cause.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Reports a command taken back after it was started and before it was waited for. */
    private int reportTakenBack(Running running) {
        log.logDebug("Command execution", String.format("COMMAND: %s", running.command()));
        log.logDebug("Command execution", "STATUS: INTERRUPTED");
        log.logDebug("Command execution", String.format("DURATION: %dms", elapsedMs(running)));
        logPartialOutput(running.output().toString(),
                         "PARTIAL_OUTPUT: <no output captured before interruption>");

        running.abandon();
        OutputFormatter.printWarning("Command interrupted by user request");
        return ExitCode.INTERRUPTED;
    }

    /**
     * Reports a command that was still running when its timeout expired.
     *
     * @param running   the process and what it has printed
     * @param timeoutMs the limit it passed
     * @return {@code 1}
     */
    private int reportTimeout(Running running, int timeoutMs) {
        long processDuration = elapsedMs(running);
        log.logError("Process execution",
                String.format("Command timed out after %dms (limit: %dms)", processDuration, timeoutMs));

        log.logDebug("Command execution", String.format("COMMAND: %s", running.command()));
        log.logDebug("Command execution", "STATUS: TIMEOUT");
        log.logDebug("Command execution", String.format("DURATION: %dms (limit: %dms)", processDuration, timeoutMs));
        logPartialOutput(running.output().toString(),
                         "PARTIAL_OUTPUT: <no output captured before timeout>");

        running.abandon();
        OutputFormatter.printError("Command timed out after " + timeoutMs + "ms");
        return 1;
    }

    /** Writes what a command printed before it was cut off to the debug log. */
    private void logPartialOutput(String partialOutput, String whenNone) {
        if (partialOutput.length() > 0) {
            log.logDebug("Command execution", String.format("PARTIAL_OUTPUT_LENGTH: %d characters", partialOutput.length()));
            log.logDebug("Command execution", "=== PARTIAL OUTPUT START ===");
            log.logDebug("Command execution", partialOutput);
            log.logDebug("Command execution", "=== PARTIAL OUTPUT END ===");
        } else {
            log.logDebug("Command execution", whenNone);
        }
    }

    /**
     * Handles a command interruption that surfaces while waiting on the process: cancels the
     * reader, force-destroys the child process, re-asserts the thread's interrupt flag, and
     * reports {@link ExitCode#INTERRUPTED}.
     */
    private int handleInterruption(Running running) {
        log.logDebug("Command execution", String.format("COMMAND: %s", running.command()));
        log.logDebug("Command execution", "STATUS: INTERRUPTED");
        log.logDebug("Command execution", String.format("DURATION: %dms", elapsedMs(running)));

        running.abandon();
        // Re-assert the interrupt flag so the registry monitor / outer loop observes it.
        Thread.currentThread().interrupt();
        OutputFormatter.printWarning("Command interrupted by user request");
        return ExitCode.INTERRUPTED;
    }
}
