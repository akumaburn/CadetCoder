package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.parsing.JobStartLine;
import com.eonmux.cadetcoder.jobs.BackgroundJob;
import com.eonmux.cadetcoder.jobs.JobRegistry;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.ExitCode;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Screens, confirms and starts the commands of {@code job start}, one or several at a time.
 *
 * <p>Each command goes through {@link CommandGate} exactly as a {@code bash} command does, and in
 * the same order: the screen, then what is about to run, then the confirmation.</p>
 */
final class JobLaunch {

    private final LoggingCommandSupport log;
    private final BooleanSupplier       interrupted;
    private final CommandGate           gate;
    private final JobRegistry           jobs;

    /**
     * @param log         the {@code job} command, whose log and audit trail each start goes to
     * @param interrupted whether whoever started this has asked for it to stop
     * @param gate        screens and confirms each command before it starts
     * @param jobs        the session's jobs, which each command is started among
     */
    JobLaunch(LoggingCommandSupport log, BooleanSupplier interrupted, CommandGate gate,
              JobRegistry jobs) {
        this.log         = log;
        this.interrupted = interrupted;
        this.gate        = gate;
        this.jobs        = jobs;
    }

    /**
     * What one attempt to start a job came to.
     *
     * @param job      the job, or {@code null} when it did not start
     * @param exitCode the exit code the attempt ends with
     */
    private record Launch(BackgroundJob job, int exitCode) {
    }

    /**
     * Starts a command in the background.
     *
     * <p>The command is every token that is not one of this command's options, joined back
     * together, which is the same rule {@code bash} follows: a model that wrote
     * {@code job start mvn -o test} meant one command of four words, and insisting it quote them
     * would fail the call rather than teach it to. The options are recognised only before the
     * command begins, so a flag belonging to the command is left for the command.</p>
     *
     * @param args everything after {@code start}
     * @return the exit code
     */
    int start(String[] args) {
        Launch launched = launch(args);
        if (launched.job() != null) {
            OutputFormatter.printInfo(
                    "It runs while you carry on, and you are told when it ends. Other independent"
                    + " work can run as jobs beside it: up to " + JobRegistry.MAX_RUNNING
                    + " at once.");
        }
        return launched.exitCode();
    }

    /**
     * Starts several commands in the background, one after another, without waiting for any.
     *
     * <h2>Why one action starts them all</h2>
     *
     * <p>A run with independent work to do started one job, waited on it, read it, and only then
     * started the next. The loop allows one action per step, so each start cost a step even when
     * the model knew all of them from the start. One action with a command on each line starts
     * them together, and they run at the same time.</p>
     *
     * <p>Each command is screened and started as a {@code job start} of its own. One that is
     * refused, or does not fit under {@link JobRegistry#MAX_RUNNING}, does not stop the others:
     * what started is reported by id, and the exit code says that something did not.</p>
     *
     * @param args an optional {@code -d <description>} for lines that give none, then one command
     *             line per argument, each as the model wrote it
     * @return 0 when every command started, 1 otherwise
     */
    int startEach(String[] args) {
        String description = null;
        int    first       = 0;
        if (args.length >= 2 && "-d".equals(args[0])) {
            description = args[1];
            first = 2;
        }
        List<String> started = new ArrayList<>();
        int          failed  = 0;
        for (int i = first; i < args.length; i++) {
            if (interrupted.getAsBoolean()) {
                OutputFormatter.printWarning("Stopped starting jobs after " + started.size() + ".");
                return ExitCode.INTERRUPTED;
            }
            List<String> argv     = JobStartLine.startArgv(args[i], description);
            Launch       launched = launch(JobStartLine.rest(argv.toArray(new String[0])));
            if (launched.job() != null) {
                started.add(launched.job().id());
            } else {
                failed++;
            }
        }
        return reportStarted(started, failed);
    }

    /**
     * Says which of several jobs started, and how to wait for them.
     *
     * @param started the ids of the jobs that started
     * @param failed  how many did not
     * @return 0 when every command started, 1 otherwise
     */
    private static int reportStarted(List<String> started, int failed) {
        if (started.isEmpty()) {
            OutputFormatter.printError("None of the " + failed + " jobs started.");
            return 1;
        }
        OutputFormatter.printInfo(
                (started.size() == 1 ? "1 job is" : started.size() + " jobs are")
                + " running at the same time: " + String.join(", ", started) + ". You are told as"
                + " each one ends. To wait, name only the jobs whose results you need next:"
                + " `job wait <id>...` returns when the first of them ends, and"
                + " `job wait --all <id>...` when every one has.");
        if (failed > 0) {
            OutputFormatter.printError(failed + (failed == 1 ? " job" : " jobs")
                                       + " did not start; the reasons are above.");
            return 1;
        }
        return 0;
    }

    /**
     * Screens, confirms and starts one command.
     *
     * @param args the arguments of one {@code job start}, without the {@code start}
     * @return what came of it
     */
    private Launch launch(String[] args) {
        JobStartLine.Started asked = JobStartLine.read(args);
        if (asked.command().isEmpty()) {
            OutputFormatter.printError("Nothing to run. `job start <command>`.");
            return new Launch(null, 1);
        }

        log.startCommandLogging("job start", args);
        log.addContext("command", asked.command());

        CommandGate.Verdict admitted = admitted(asked);
        if (!admitted.allowed()) {
            log.completeCommandLogging(admitted.exitCode());
            return new Launch(null, admitted.exitCode());
        }
        Launch launched = started(asked);
        log.completeCommandLogging(launched.exitCode());
        return launched;
    }

    /**
     * Screens a command, says what is about to run, and confirms it.
     *
     * @param asked the command and what it is for
     * @return whether it may run
     */
    private CommandGate.Verdict admitted(JobStartLine.Started asked) {
        String              command  = asked.command();
        String              said     = asked.description();
        CommandGate.Request request  = new CommandGate.Request(command, said, false);
        CommandGate.Verdict screened = gate.screen(log, request);
        if (!screened.allowed()) {
            return screened;
        }

        OutputFormatter.printHeader("Background: " + command);
        if (said != null && !said.isBlank()) {
            OutputFormatter.printInfo("Description: " + said);
        }
        return gate.confirm(log, request, screened);
    }

    /**
     * Starts a command that has been allowed to run.
     *
     * @param asked the command and what it is for
     * @return the job, or why it did not start
     */
    private Launch started(JobStartLine.Started asked) {
        try {
            BackgroundJob job = jobs.start(asked.command(), asked.description(),
                                           new File(System.getProperty("user.dir")));
            OutputFormatter.printSuccess(
                    "Started " + job.id() + job.pid().map(pid -> " (pid " + pid + ")").orElse("")
                    + ".");
            return new Launch(job, 0);
        } catch (IllegalStateException tooMany) {
            OutputFormatter.printError(tooMany.getMessage());
            return new Launch(null, 1);
        } catch (IOException cannotStart) {
            OutputFormatter.printError("Could not start the job: " + cannotStart.getMessage());
            return new Launch(null, 1);
        }
    }
}
