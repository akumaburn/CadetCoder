package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.SafetyCheck;
import com.eonmux.cadetcoder.security.Safeguards;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.ExitCode;
import picocli.CommandLine.*;

import java.io.IOException;
import java.util.Arrays;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.concurrent.Callable;

/**
 * Runs one shell command and waits for it.
 *
 * <p>The command is screened and confirmed by {@link CommandGate}, then run as a process by
 * {@link ShellProcessRun}.</p>
 */
@Command (name = "bash", description = "Run one shell command")
public final class BashCommand extends LoggingCommandSupport implements CommandRegistry.Command, CommandRegistry.InterruptibleCommand, Callable<Integer> {

    private static final int DEFAULT_TIMEOUT  = 120_000; // 2 minutes
    private static final int MAX_TIMEOUT      = 600_000;     // 10 minutes

    @Parameters (index = "0..*", description = "The bash command to execute")
    private String[] commandParts;
    @Option (names = {"-t", "--timeout"}, description = "Timeout in milliseconds (max 600000)")
    private Integer timeout;
    @Option (names = {"-d", "--description"}, description = "Description of what this command does")
    private String description;
    @Option (names = {"-f", "--force"}, description = "Force execution without confirmation")
    private boolean force;

    private CommandRegistry.InterruptionContext interruptionContext;

    /** The commands of this tool, to recognise one given to the shell as a program. */
    private final CommandRegistry registry;
    /** Screens and confirms each command line before it runs. */
    private final CommandGate     gate;

    /**
     * @param registry   the commands of this tool, to recognise one given to the shell as a program
     * @param safeguards the run's safety policy, which each command line is screened against
     * @param check      the model, asked whether a command line may run when the permission mode
     *                   is auto
     */
    public BashCommand(CommandRegistry registry, Safeguards safeguards, SafetyCheck check) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.gate     = new CommandGate(safeguards, check);
    }

    @Override
    public int execute(String[] args) {
        startCommandLogging("bash", args);
        int result = 1;
        try {
            result = executeLogged(args);
            return result;
        } finally {
            completeCommandLogging(result);
        }
    }

    /** Reads the arguments and runs what they ask for, inside the command's logging. */
    private int executeLogged(String[] args) {
        if (args.length == 0) {
            logErrorQuietly("execute", "No command provided");
            OutputFormatter.printError("No command provided");
            return 1;
        }

        logStep("Parsing command arguments");
        Invocation asked = read(args);
        if (asked.error() != null) {
            logErrorQuietly("argument parsing", asked.error());
            OutputFormatter.printError(asked.error());
            return 1;
        }
        recordInvocation(asked);

        logStep("Executing bash command", asked.command());
        return run(asked);
    }

    /** Puts what the invocation asked for into the command's log. */
    private void recordInvocation(Invocation asked) {
        if (asked.timeoutMs() != DEFAULT_TIMEOUT) {
            logStep("Setting timeout", asked.timeoutMs() + "ms");
        }
        if (asked.description() != null) {
            logStep("Setting description", asked.description());
        }
        if (asked.force()) {
            logStep("Enabling force execution");
        }
        addContext("command", asked.command());
        addContext("timeout", asked.timeoutMs());
        addContext("forced", asked.force());
    }

    /**
     * What one {@code bash} invocation asked for.
     *
     * @param command     the shell command line, joined as it will be run
     * @param description what the caller said it is for, or {@code null}
     * @param timeoutMs   how long it may take
     * @param force       whether the confirmation was answered in advance
     * @param error       what is wrong with the arguments, or {@code null} when they are usable
     */
    record Invocation(String command, String description, int timeoutMs, boolean force,
                      String error) {

        /** An invocation whose arguments cannot be used, and why. */
        static Invocation unusable(String error) {
            return new Invocation("", null, 0, false, error);
        }
    }

    /**
     * Reads this command's own options off the front of its arguments.
     *
     * <h2>Why the rule is here rather than inline</h2>
     *
     * <p>Two callers need the same answer. This command screens and runs the line it finds, and
     * {@code ActionRun} screens the same invocation before dispatching it. Screening the whole argv
     * there instead reads the {@code -f} of {@code bash -f awk '...'} as the program about to run,
     * and the refusal names it. One rule, asked twice.</p>
     *
     * <p>The options are recognised ONLY before the shell command begins, and an explicit
     * {@code --} ends them early. Scanning every token steals flags belonging to the command being
     * RUN:</p>
     *
     * <pre>
     *   bash rm -f build/   -&gt; "-f" becomes force-execute (skipping the confirmation gate!)
     *                          and the command actually run is "rm build/"
     *   bash ls -d /tmp     -&gt; "-d" eats "/tmp" as a description; bare "ls" runs in the CWD
     *   bash find . -t f    -&gt; "-t" eats "f" as a timeout -&gt; "Invalid timeout value: f"
     * </pre>
     *
     * <p>Stopping at the first non-option token matches every prefix-runner convention
     * ({@code timeout}, {@code env}, {@code nohup}) and is what the usage string already implied.</p>
     *
     * @param args the arguments as given
     * @return what was asked for, or an {@link Invocation#error()} saying what is wrong with it
     */
    static Invocation read(String[] args) {
        return new OwnOptions(args == null ? new String[0] : args).invocation();
    }

    /**
     * One pass over the front of an argument list, taking this command's options until the shell
     * command begins. Not thread-safe; each {@link #read} makes its own.
     */
    private static final class OwnOptions {

        private final String[] args;
        private int            next;
        private String         description;
        private int            timeoutMs = DEFAULT_TIMEOUT;
        private boolean        force;
        private String         error;

        OwnOptions(String[] args) {
            this.args = args.clone();
        }

        Invocation invocation() {
            boolean optionsGoOn = true;
            while (optionsGoOn && next < args.length) {
                optionsGoOn = takeOption(args[next]);
            }
            if (error != null) {
                return Invocation.unusable(error);
            }
            // First token that is not one of this command's options starts the shell command;
            // everything from here on belongs to it, flags included.
            String command = String.join(" ", Arrays.asList(args).subList(next, args.length));
            return new Invocation(command, description, timeoutMs, force, null);
        }

        /**
         * Consumes the option at the cursor.
         *
         * @param token the token at the cursor
         * @return whether another option may follow; {@code false} when the command begins here,
         *         after an explicit {@code --}, or at an unusable option
         */
        private boolean takeOption(String token) {
            switch (token) {
                case "--":
                    next++;
                    return false;
                case "-f":
                case "--force":
                    force = true;
                    next++;
                    return true;
                case "-t":
                case "--timeout":
                    return takeTimeout(token);
                case "-d":
                case "--description":
                    description = valueOf(token);
                    return error == null;
                default:
                    return false;
            }
        }

        /** Consumes a timeout option and its value. */
        private boolean takeTimeout(String token) {
            String value = valueOf(token);
            if (value == null) {
                return false;
            }
            try {
                timeoutMs = Integer.parseInt(value);
                return true;
            } catch (NumberFormatException e) {
                error = "Invalid timeout value: " + value;
                return false;
            }
        }

        /** The value after an option, or {@code null} with the error set when there is none. */
        private String valueOf(String token) {
            if (next + 1 >= args.length) {
                error = "Missing value for " + token;
                return null;
            }
            next += 2;
            return args[next - 1];
        }
    }

    /**
     * Screens, confirms and runs one invocation.
     *
     * @param asked what the invocation asked for
     * @return the exit code
     */
    private int run(Invocation asked) {
        String command = asked.command();
        logStep("Starting security validation", command);

        // Screened and confirmed by the same gate `job start` uses, so the way of running a command
        // that nobody waits for cannot end up screened differently from this one. See CommandGate.
        CommandGate.Request request  = new CommandGate.Request(command, asked.description(), asked.force());
        CommandGate.Verdict screened = gate.screen(this, request);
        if (!screened.allowed()) {
            return screened.exitCode();
        }
        OptionalInt timeoutMs = boundedTimeout(asked.timeoutMs());
        if (timeoutMs.isEmpty()) {
            return 1;
        }

        OutputFormatter.printHeader("Command: " + command);
        if (asked.description() != null) {
            OutputFormatter.printInfo("Description: " + asked.description());
        }

        CommandGate.Verdict confirmed = gate.confirm(this, request, screened);
        if (!confirmed.allowed()) {
            return confirmed.exitCode();
        }
        return started(command, timeoutMs.getAsInt());
    }

    /**
     * The timeout to run with, held to {@link #MAX_TIMEOUT}.
     *
     * @param requestedMs what the invocation asked for
     * @return the timeout, or empty when the request cannot be used (an error has been printed)
     */
    private static OptionalInt boundedTimeout(int requestedMs) {
        if (requestedMs < 0) {
            OutputFormatter.printError("Timeout cannot be negative");
            return OptionalInt.empty();
        }
        if (requestedMs > MAX_TIMEOUT) {
            OutputFormatter.printWarning("Timeout exceeds maximum (" + MAX_TIMEOUT + "ms), using maximum");
            return OptionalInt.of(MAX_TIMEOUT);
        }
        return OptionalInt.of(requestedMs);
    }

    /**
     * Starts the process, unless the command was taken back while it was being screened.
     *
     * @param command   the shell command line
     * @param timeoutMs how long it may take
     * @return the exit code
     */
    private int started(String command, int timeoutMs) {
        // Asked before the process is started, not after. Asked only afterwards, a command that had
        // already been taken back was run anyway and then killed -- and whatever it managed to do in
        // between, it did. The check after the start stays: an interruption can also arrive while
        // the process is being set up, and that one has a process to kill.
        if (shouldInterrupt()) {
            logDebug("Command execution", String.format("COMMAND: %s", command));
            logDebug("Command execution", "STATUS: INTERRUPTED BEFORE STARTING");
            OutputFormatter.printWarning("Command interrupted by user request");
            return ExitCode.INTERRUPTED;
        }
        try {
            return new ShellProcessRun(this, this::shouldInterrupt, registry).run(command, timeoutMs);
        } catch (IOException e) {
            logErrorQuietly("Process creation", "Failed to execute command", e);
            OutputFormatter.printError("Failed to execute command: " + e.getMessage());
            return 1;
        }
    }

    @Override
    public String getUsage() {
        return "bash [-t|--timeout <ms>] [-d|--description <desc>] [-f|--force] [--] <command...>\n"
             + "  Options must come BEFORE the command; everything from the first non-option\n"
             + "  token on is the shell command, so its own flags are passed through untouched.\n"
             + "  Use -- when the command itself starts with a dash:\n"
             + "    bash -- -x";
    }

    @Override
    public void setInterruptionContext(CommandRegistry.InterruptionContext context) {
        this.interruptionContext = context;
    }

    @Override
    public Integer call() {
        if (commandParts == null || commandParts.length == 0) {
            logErrorQuietly("call", "No command provided");
            OutputFormatter.printError("No command provided");
            return 1;
        }
        String command = String.join(" ", commandParts);
        return run(new Invocation(command, description,
                                  timeout != null ? timeout : DEFAULT_TIMEOUT, force, null));
    }
}
