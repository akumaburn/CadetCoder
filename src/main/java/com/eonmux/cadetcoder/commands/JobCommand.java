package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.SafetyCheck;
import com.eonmux.cadetcoder.ai.parsing.JobStartLine;
import com.eonmux.cadetcoder.jobs.BackgroundJob;
import com.eonmux.cadetcoder.jobs.JobRegistry;
import com.eonmux.cadetcoder.security.Safeguards;
import com.eonmux.cadetcoder.timers.TimerInterval;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.Ticker;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Work left running while the conversation goes on.
 *
 * <h2>What this is for</h2>
 *
 * <p>{@code bash} waits for what it starts, which is right for almost everything: a command that
 * takes a second is best answered by its output. It is wrong for the things that take longer than a
 * step. A full build, a test suite, a server that has to be up while something is tried against it
 * -- waiting for those spends the step, then the timeout, and the run is over before the thing it
 * was waiting for finished. Without jobs the alternative is to not run them at all.</p>
 *
 * <p>A job is the same command, started and then let go. The step ends at once with an id, the
 * output accumulates, and the ending is announced into a later prompt. Between those two the agent
 * gets on with something else, which is the entire point: a build and a code review are not in each
 * other's way.</p>
 *
 * <h2>Why starting is screened like any other command</h2>
 *
 * <p>It is the same shell, and a command nobody waits for is if anything the one worth screening
 * most carefully -- it runs unattended, for as long as it likes. {@link CommandGate} is the screen
 * {@code bash} uses, asked here in the same order.</p>
 *
 * <p>Thread-safety: the interruption context is written by the registry's thread and read by the
 * command's, so it is volatile. Otherwise not thread-safe: the logging state it inherits belongs
 * to one invocation at a time.</p>
 */
@picocli.CommandLine.Command (name = "job",
        description = "Run a command in the background and check on it later")
public final class JobCommand extends LoggingCommandSupport
        implements CommandRegistry.InterruptibleCommand {

    /** Flags that take a value, so {@code --lines=40} means the same as {@code --lines 40}. */
    private static final Set<String> VALUE_FLAGS =
            Set.of("--description", "-d", "--lines", "-n", "--timeout", "-t");

    /** How long a wait lasts when nobody says. */
    static final long DEFAULT_WAIT_SECONDS = 600;

    /**
     * How long one blocking wait may last, however long the job takes.
     *
     * <p>An hour, so a run waiting on a fit that takes forty minutes asks once rather than four
     * times. Every wait that runs out costs a model call to decide to wait again.</p>
     */
    static final long MAX_WAIT_SECONDS = 3600;

    private volatile CommandRegistry.InterruptionContext interruptionContext;

    /** Screens and confirms each command before it starts, as {@code bash} does. */
    private final CommandGate gate;

    /** The session's jobs, which this starts, lists, waits for and stops. */
    private final JobRegistry jobs;

    /** What says when a wait has lasted as long as it was asked to. */
    private final Ticker ticker;

    /**
     * @param safeguards the run's safety policy, which each command is screened against
     * @param check      the model, asked whether a command may run when the permission mode is
     *                   auto
     * @param jobs       the session's jobs, which this starts, lists, waits for and stops
     * @param ticker     what says when a wait has lasted as long as it was asked to
     */
    public JobCommand(Safeguards safeguards, SafetyCheck check, JobRegistry jobs, Ticker ticker) {
        this.gate   = new CommandGate(safeguards, check);
        this.jobs   = Objects.requireNonNull(jobs, "jobs");
        this.ticker = Objects.requireNonNull(ticker, "ticker");
    }

    @Override
    public void setInterruptionContext(CommandRegistry.InterruptionContext context) {
        this.interruptionContext = context;
    }

    /** @return whether whoever started this has asked for it to stop */
    private boolean interrupted() {
        return (interruptionContext != null && interruptionContext.isInterrupted())
               || Thread.currentThread().isInterrupted();
    }

    /** What a {@code job} invocation can be asked to do, by each word it answers to. */
    private enum Subcommand {
        START("start", "run"),
        START_EACH(JobStartLine.START_EACH),
        LIST("list", "status", "ls"),
        OUTPUT("output", "log", "read"),
        STOP("stop", "kill", "cancel"),
        WAIT("wait");

        private final Set<String> words;

        Subcommand(String... words) {
            this.words = Set.of(words);
        }

        /** The subcommand a word names, case aside, or {@code null} when it names none. */
        static Subcommand named(String word) {
            String asked = word.toLowerCase(Locale.ROOT);
            for (Subcommand subcommand : values()) {
                if (subcommand.words.contains(asked)) {
                    return subcommand;
                }
            }
            return null;
        }
    }

    @Override
    public int execute(String[] args) {
        if (args == null || args.length == 0) {
            return list();
        }
        // A command this is about to run is never rewritten on the way in. `job start curl
        // -d='{"a":1}' https://x` expanded as this command's own flags becomes `-d` followed by
        // `{"a":1}`, which `read` then takes for the job's description -- the payload disappears
        // and the job runs a different request. `bash` keeps its line byte-intact for the same
        // reason; `read` understands `-d=value` itself so nothing is lost by not expanding here.
        String[] expanded = JobStartLine.starts(args[0]) || JobStartLine.START_EACH.equals(args[0])
                            ? args
                            : CommandOptions.expandInlineValues(args, VALUE_FLAGS);
        Subcommand subcommand = Subcommand.named(expanded[0]);
        if (subcommand == null) {
            OutputFormatter.printError("Unknown job subcommand: " + expanded[0]);
            OutputFormatter.printInfo(getUsage());
            return 1;
        }
        return dispatch(subcommand, JobStartLine.rest(expanded));
    }

    /** Runs one subcommand with the arguments that follow it. */
    private int dispatch(Subcommand subcommand, String[] rest) {
        switch (subcommand) {
            case START:
                return new JobLaunch(this, this::interrupted, gate, jobs).start(rest);
            case START_EACH:
                return new JobLaunch(this, this::interrupted, gate, jobs).startEach(rest);
            case OUTPUT:
                return JobOutputView.show(jobs, rest);
            case STOP:
                return stop(rest);
            case WAIT:
                return new JobWait(this::interrupted, jobs, ticker).waitFor(rest);
            default:
                return list();
        }
    }

    /**
     * Reads this subcommand's own options off the front of its arguments.
     *
     * <h2>Why the rule is here rather than inline</h2>
     *
     * <p>Two callers need the same answer, which is the lesson {@code BashCommand.read} already
     * records. This subcommand screens and runs the line it finds, and {@code ActionRun} screens the
     * same invocation before dispatching it -- and a screen that read the whole argument list would
     * take {@code start} for the program about to run, so the line it refused or allowed would not
     * be the line that ran.</p>
     *
     * <p>The options are recognised ONLY before the shell command begins, and an explicit
     * {@code --} ends them early, so a flag belonging to the command is left for the command.</p>
     *
     * @param args everything after {@code start}
     * @return what was asked for
     */
    static JobStartLine.Started read(String[] args) {
        return JobStartLine.read(args);
    }

    /**
     * The argument list a {@code job} action should be dispatched with.
     *
     * <h2>Why the command is not tokenised</h2>
     *
     * <p>A model writes {@code ARGS: start grep -r "foo bar" .} on one line, and an argument list
     * made by splitting that line and then joined back with single spaces is a different command:
     * {@code grep -r foo bar .}, run without complaint. {@code bash} avoids this by being handed
     * its whole command line as one argument, and this is the same arrangement one subcommand
     * deeper -- the subcommand is a token, and everything it is to run stays as it was written.</p>
     *
     * <p>Only a subcommand that RUNS something needs this. {@code list}, {@code output},
     * {@code stop} and {@code wait} take an id and some flags, which are tokens like any other.</p>
     *
     * <h2>Several commands in one action</h2>
     *
     * <p>When the text after {@code start} holds more than one non-blank line, each line is one
     * job, with its own optional {@code -d}, and the action is dispatched as
     * {@code start-each}. A description the action gives applies to each line that gives none of
     * its own. A line may repeat {@code job start} in front of its command, which is how the form
     * is often written.</p>
     *
     * @param rawLine     the whole argument line, as the model wrote it
     * @param description what the action said the job is for, or {@code null}
     * @return the argv to dispatch, empty when there is nothing to dispatch
     */
    public static List<String> argvFor(String rawLine, String description) {
        return JobStartLine.argvFor(rawLine, description);
    }

    /**
     * The shell command a {@code job} invocation would run, when it starts exactly one.
     *
     * @param args the whole argument list, as it was written
     * @return the command line, or {@code null} when this invocation starts nothing or several
     */
    public static String startedCommand(String[] args) {
        List<String> commands = startedCommands(args);
        return commands.size() == 1 ? commands.get(0) : null;
    }

    /**
     * Every shell command a {@code job} invocation would run.
     *
     * <p>Read the way {@link #execute} reads them, so each line screened here is a line that runs.
     * A screen shown only the first command of several would let the rest through unread.</p>
     *
     * @param args the whole argument list, as it was written
     * @return the command lines in the order they would start; empty when it starts nothing
     */
    public static List<String> startedCommands(String[] args) {
        if (args == null || args.length == 0) {
            return List.of();
        }
        // Unexpanded, exactly as execute() dispatches it, so the line screened here is the line
        // that runs.
        if (JobStartLine.starts(args[0])) {
            String command = read(JobStartLine.rest(args)).command();
            return command.isEmpty() ? List.of() : List.of(command);
        }
        if (!JobStartLine.START_EACH.equals(args[0])) {
            return List.of();
        }
        int          first    = args.length >= 3 && "-d".equals(args[1]) ? 3 : 1;
        List<String> commands = new ArrayList<>();
        for (int i = first; i < args.length; i++) {
            List<String> argv    = JobStartLine.startArgv(args[i], null);
            String       command = read(JobStartLine.rest(argv.toArray(new String[0]))).command();
            if (!command.isEmpty()) {
                commands.add(command);
            }
        }
        return List.copyOf(commands);
    }

    /** Shows every job and where it has got to. */
    private int list() {
        List<BackgroundJob> all = jobs.all();
        if (all.isEmpty()) {
            OutputFormatter.printInfo(
                    "No background jobs. `job start <command>` runs one without waiting for it.");
            return 0;
        }
        OutputFormatter.printSubheader("Background jobs");
        for (BackgroundJob job : all) {
            OutputFormatter.printInfo(String.format("  %-4s %-9s %-8s %s",
                                                    job.id(),
                                                    JobOutcome.of(job),
                                                    TimerInterval.render(job.runtime()),
                                                    job.command()));
            long pending = job.pending();
            if (pending > 0) {
                OutputFormatter.printInfo(String.format("       %d unread %s; `job output %s`",
                                                        pending, pending == 1 ? "line" : "lines",
                                                        job.id()));
            }
        }
        return 0;
    }

    /**
     * Stops one job, or all of them.
     *
     * @param args the id, or {@code all}
     * @return the exit code
     */
    private int stop(String[] args) {
        if (args.length == 0) {
            OutputFormatter.printError("Which job? `job stop <id>`, or `job stop all`.");
            return 1;
        }
        if ("all".equalsIgnoreCase(args[0].trim())) {
            List<BackgroundJob> stopped = jobs.stopAll();
            OutputFormatter.printSuccess(stopped.isEmpty()
                    ? "There were no jobs to stop."
                    : "Stopped " + stopped.size() + (stopped.size() == 1 ? " job." : " jobs."));
            return 0;
        }
        Optional<BackgroundJob> found = jobs.find(args[0]);
        if (found.isEmpty()) {
            OutputFormatter.printError("No job called " + args[0].trim()
                                       + ". `job list` shows them.");
            return 1;
        }
        if (found.get().stop()) {
            OutputFormatter.printSuccess("Stopped " + found.get().id() + ".");
            return 0;
        }
        OutputFormatter.printInfo(found.get().id() + " had already finished.");
        return 0;
    }

    /**
     * How far a running job has got: how long it has run, how much it has printed, and the latest
     * line.
     *
     * <h2>Why a wait that runs out says this</h2>
     *
     * <p>A bare "still running", the same sentence every time, makes the second such wait, to the
     * guard that stops an agent repeating itself, the same command with the same result, and it is
     * refused as a loop; the agent cannot wait on its own job and goes to {@code ps} and
     * {@code jstack} to learn what this line tells it. The run time differs every time it is asked,
     * and the rest is what the agent is trying to find out.</p>
     *
     * <p>The latest line is read without moving the job's read position, so {@code job output}
     * still shows it as new. It is quoted whole: a line cut short could hide the part that
     * matters.</p>
     *
     * @param job a job that has not finished
     * @return one line about it
     */
    static String progress(BackgroundJob job) {
        return JobWait.progress(job);
    }

    @Override
    public String getUsage() {
        return "job start [-d <description>] <command>   run it without waiting for it\n"
             + "job list                                 every job, and where it has got to\n"
             + "job output <id> [--all] [-n <lines>]     what it printed; new lines by default\n"
             + "job stop <id>|all                        end one, or all of them\n"
             + "job wait [<id>...] [--all] [-t <seconds>] block until one ends, or all of them\n"
             + "A wait skips jobs whose ending you were already told of.\n"
             + "Up to " + JobRegistry.MAX_RUNNING + " jobs run at the same time.\n"
             + "A job outlives the step that started it. You are told when one ends.";
    }
}
