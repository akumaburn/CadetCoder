package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.error.FailureReporter;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.OutputRouter;

import com.eonmux.cadetcoder.util.InterruptSignal;
import com.eonmux.cadetcoder.util.Ticker;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * Registers and executes commands for CadetCoder.
 *
 * <p>A new registry is empty; {@code CommandFactory} fills one with every command. Not
 * thread-safe for registration: register and unregister on the thread that owns the registry.
 * Dispatching from several threads is safe once registration is done, since it only reads.</p>
 */
public class CommandRegistry {
    private final Map<String, Command> commands = new HashMap<>();
    /** Runs each command and records how it ended. */
    private final CommandRun           runs;

    /**
     * @param failures records a failure that escaped a command
     * @param queued   the lines the person queues in the shell; a command handed to a thread of its
     *                 own takes them over there
     * @param ticker   what the time each command ran for is measured on
     */
    public CommandRegistry(FailureReporter failures, QueuedMessages queued, Ticker ticker) {
        this.runs = new CommandRun(failures, queued, ticker);
    }

    /**
     * Executes a command by name with the provided arguments, falling back to {@code chat} when the
     * name is not registered.
     *
     * <p>For bare input, where falling back to chat <em>is</em> the intent: the original command
     * name becomes the first word of the request.</p>
     *
     * @param name The name of the command
     * @param args The arguments for the command
     * @return The exit code of the command
     */
    public int executeCommand(String name, String[] args) {
        if (isBlank(name)) {
            return reportNoCommand();
        }
        String[] given   = args == null ? new String[0] : args;
        Command  command = commands.get(keyOf(name));
        if (command != null) {
            return dispatch(name, command, given);
        }
        Command chat = commands.get("chat");
        if (chat == null) {
            return reportUnknownCommand(keyOf(name));
        }
        String[] request = new String[given.length + 1];
        request[0] = name;
        System.arraycopy(given, 0, request, 1, given.length);
        return dispatch(name, chat, request);
    }

    /**
     * Executes a registered command by name, and answers an unregistered name as unknown.
     *
     * <p>For a name the user gave <em>explicitly</em> -- written with a leading {@code /} (see
     * {@link com.eonmux.cadetcoder.commands.InputRouter}) -- and for a name a model gave. Forwarding
     * an explicit command to the model is the wrong answer twice over: a typo such as
     * {@code /raed pom.xml} would become a billed LLM round trip instead of a one-line "unknown
     * command", and the user would never learn the name was wrong.</p>
     *
     * @param name The name of the command
     * @param args The arguments for the command
     * @return The exit code of the command
     */
    public int executeRegistered(String name, String[] args) {
        if (isBlank(name)) {
            return reportNoCommand();
        }
        Command command = commands.get(keyOf(name));
        if (command == null) {
            return reportUnknownCommand(keyOf(name));
        }
        return dispatch(name, command, args == null ? new String[0] : args);
    }

    private static boolean isBlank(String name) {
        return name == null || name.trim().isEmpty();
    }

    private static String keyOf(String name) {
        return name.trim().toLowerCase();
    }

    private static int reportNoCommand() {
        OutputFormatter.printError("No command given.");
        return 1;
    }

    private int dispatch(String name, Command command, String[] args) {
        if (asksHowItIsUsed(args)) {
            return printUsageOf(command);
        }
        return runs.run(name, command, args);
    }

    /**
     * Whether the arguments are a question about how the command is used rather than arguments.
     *
     * <h2>Why this is asked here and not in each command</h2>
     *
     * <p>Only the three picocli-parsed commands answered {@code --help}; everywhere else it was
     * just another argument, so the first thing anyone types at an unfamiliar command did something
     * else with it. {@code chat --help} sent the two words to the model and billed the call,
     * {@code websearch --help} searched the web for them, {@code bash --help} offered to run
     * {@code --help} as a shell command, and {@code plan --help} opened an interactive planning
     * session. Every command already owns one description of its own usage -- the text
     * {@code help &lt;command&gt;} prints -- so the answer existed in all of them and was reachable
     * in almost none.</p>
     *
     * <p>This is the one point every invocation passes through, from the command line and from the
     * shell's prompt alike, so a command written later answers the question without having to
     * remember to.</p>
     *
     * <p>Only the FIRST argument counts. Further along, the word belongs to the command:
     * {@code runs show --help} asks for a run by that name and is answered by saying there is none,
     * rather than by a usage block that ignores what was asked.</p>
     *
     * @param args the arguments the command was given
     * @return whether to print the usage instead of running the command
     */
    private static boolean asksHowItIsUsed(String[] args) {
        return args.length > 0 && ("-h".equals(args[0]) || "--help".equals(args[0]));
    }

    /**
     * Prints one command's usage, spelled for the surface it is being read on.
     *
     * @param command the command that was asked about
     * @return {@code 0} -- being told how something is used is not a failure
     */
    private static int printUsageOf(Command command) {
        String usage = command.getUsage();
        if (usage == null || usage.trim().isEmpty()) {
            OutputFormatter.printError("That command does not say how it is used.");
            return 1;
        }
        OutputFormatter.println(CommandUsage.render(usage));
        return 0;
    }

    /** @return the registered names, less the ones a model is refused for starting a loop */
    private SortedSet<String> commandsAModelMayRun() {
        SortedSet<String> names = new TreeSet<>();
        for (String name : commands.keySet()) {
            if (!ModelDispatch.startsALoop(name)) {
                names.add(name);
            }
        }
        return names;
    }

    /**
     * Reports an unregistered command name with concrete next steps.
     *
     * <p>Every registered name on one unsorted line is 40+ words of noise for what is almost always
     * a typo. This names the closest matches instead and points at
     * {@code /help}.</p>
     *
     * <p>Every suggestion is spelled for the surface the reader is on. A suggestion the user cannot
     * type as written is barely a suggestion: "/read" is wrong on the command line, "cadet read" is
     * wrong at the shell prompt, and this message is reached from both.</p>
     *
     * @param commandKey the lower-cased name that was not found
     * @return {@code 1}, always -- an unknown command is a failure
     */
    private int reportUnknownCommand(String commandKey) {
        OutputFormatter.printError("Unknown command: " + commandKey);
        String prefix = OutputRouter.getInstance().commandPrefix();
        suggestCloseNames(commandKey, prefix);
        if (ModelDispatch.isModelDriven()) {
            // A model's action is never sent to the AI, and /help is not an action it can take:
            // told to run it, a model ran `help` and `/help` and got "Unknown command" for both.
            OutputFormatter.printInfo(commands.isEmpty()
                    ? "No commands are available at all."
                    : "The commands there are: " + String.join(", ", commandsAModelMayRun()) + ".");
            return 1;
        }
        OutputFormatter.printInfo("Run '" + prefix + "help' to list every command. Anything that is "
                + "not a command name is sent to the AI.");
        return 1;
    }

    /** Names up to three registered commands close to the one asked for, if there are any. */
    private void suggestCloseNames(String commandKey, String prefix) {
        List<String> suggestions = InputRouter.suggest(commandKey, commands.keySet(), 3);
        if (suggestions.isEmpty()) {
            return;
        }
        StringBuilder message = new StringBuilder("Did you mean: ");
        for (int i = 0; i < suggestions.size(); i++) {
            if (i > 0) {
                message.append(", ");
            }
            message.append(prefix).append(suggestions.get(i));
        }
        message.append('?');
        OutputFormatter.printInfo(message.toString());
    }

    /**
     * Retrieves the registered commands.
     *
     * <p>The returned map is a read-only view. The registry's own map would let anything holding it
     * add or drop a command for the whole process through what reads as an accessor. Registration
     * is a real operation and has real methods; see {@link #register} and {@link #unregister}.</p>
     *
     * @return an unmodifiable map of command names to Command instances
     */
    public Map<String, Command> getCommands() {
        return Collections.unmodifiableMap(commands);
    }

    /**
     * Registers a command under the name it declares, replacing any command already there.
     *
     * <p>The name is the one in the command's picocli {@code @Command(name=...)}, lower-cased, so
     * the registry key matches the advertised command name (e.g. PlanModeCommand -&gt; "plan",
     * UberModeCommand -&gt; "ubermode"). Without a usable annotation name it is the class name,
     * less its {@code Command} suffix (XxxCommand -&gt; "xxx").</p>
     *
     * @param command the command to dispatch for its name
     * @return the command previously registered under that name, or {@code null}
     */
    public Command register(Command command) {
        return register(nameOf(command), command);
    }

    /** The name a command declares; see {@link #register(Command)}. */
    private static String nameOf(Command command) {
        picocli.CommandLine.Command annotation =
                command.getClass().getAnnotation(picocli.CommandLine.Command.class);
        if (annotation != null && annotation.name() != null && !annotation.name().isEmpty()
                && !"<main class>".equals(annotation.name())) {
            return annotation.name().toLowerCase();
        }
        String className = command.getClass().getSimpleName();
        if (className.endsWith("Command")) {
            className = className.substring(0, className.length() - "Command".length());
        }
        return className.toLowerCase();
    }

    /**
     * Registers a command under {@code name}, replacing any command already there.
     *
     * @param name    the registry key, lower-cased by the caller's convention
     * @param command the command to dispatch for that name
     * @return the command previously registered under that name, or {@code null}
     */
    public Command register(String name, Command command) {
        return commands.put(name, command);
    }

    /**
     * Removes the command registered under {@code name}.
     *
     * @param name the registry key
     * @return the command that was removed, or {@code null} if there was none
     */
    public Command unregister(String name) {
        return commands.remove(name);
    }

    /**
     * Retrieves a command by its name.
     *
     * @param name The name of the command to retrieve
     * @return The command if found, or null if no command is registered with the given name
     */
    public Command getCommand(String name) {
        return commands.get(name);
    }

    /**
     * Command interface to be implemented by all commands.
     */
    public interface Command {
        /**
         * Executes the command with the given arguments.
         *
         * @param args The arguments for the command
         * @return The exit code of the command
         */
        int execute(String[] args);

        /**
         * What this command does, in one short line.
         *
         * <p>Read from the command's {@code @Command} annotation, which is also where the registry
         * takes its name from. A command that declared the text twice -- once in the annotation and
         * once in an override -- had two descriptions that could disagree, and seven of them did:
         * the reader saw whichever one the surface they were on happened to consult.</p>
         *
         * <p>The search walks up the class hierarchy because picocli's annotation is not
         * {@code @Inherited}: a subclass of a command -- a test double that fixes one behaviour,
         * say -- is still that command and still describes itself the same way.</p>
         *
         * @return the description, or an empty string if no class in the hierarchy is annotated
         */
        default String getDescription() {
            for (Class<?> type = getClass(); type != null; type = type.getSuperclass()) {
                picocli.CommandLine.Command annotation =
                        type.getAnnotation(picocli.CommandLine.Command.class);
                if (annotation != null) {
                    return String.join(" ", annotation.description());
                }
            }
            return "";
        }

        /**
         * Provides usage information for the command.
         *
         * @return The command usage
         */
        String getUsage();
    }
    
    /**
     * Interface for commands that support interruption
     */
    public interface InterruptibleCommand extends Command {
        /**
         * Sets the interruption context for this command
         */
        void setInterruptionContext(InterruptionContext context);

        /**
         * Whether the user has taken this command back.
         *
         * @return whether to stop at the next point it is safe to
         */
        default boolean shouldInterrupt() {
            return stopWasAsked(null);
        }

        /**
         * The one rule for "has this been taken back", wherever it is asked.
         *
         * <h2>Why all three are consulted</h2>
         *
         * <p>The same event arrives by three routes and no single one of them sees it first every
         * time. {@link InterruptSignal} is set the instant the user presses the key, and is the only
         * one of the three that is true immediately. The context is written by the registry's
         * monitor, which polls, so it lags by up to its poll interval. The thread's own flag is set
         * when something blocking has to be unwedged, and is the only route a command reached
         * outside the registry ever gets.</p>
         *
         * <p>Answered from one of them alone, a command's checkpoints stop meaning what they were
         * written to mean. {@code bash} asks before it starts a process precisely so that a command
         * taken back is never run -- but read off the context alone, that question answered "no" for
         * the whole gap between the key press and the next poll, and the process was started anyway.
         * Read off the thread flag alone, it answered "no" until something happened to interrupt the
         * thread, which for a command busy in a directory walk is never.</p>
         *
         * @param given the context the registry handed the command, or {@code null} if it has none
         * @return whether the user has asked for this to stop
         */
        static boolean stopWasAsked(InterruptionContext given) {
            return InterruptSignal.isRequested()
                   || (given != null && given.isInterrupted())
                   || Thread.currentThread().isInterrupted();
        }
    }
    
    /**
     * Context for managing command interruption
     */
    public static class InterruptionContext {
        private volatile boolean interrupted = false;
        private volatile boolean completed = false;
        private volatile int exitCode = 0;
        private volatile Exception exception = null;
        
        public boolean isInterrupted() {
            return interrupted;
        }
        
        public void setInterrupted(boolean interrupted) {
            this.interrupted = interrupted;
        }
        
        public boolean isCompleted() {
            return completed;
        }
        
        public void setCompleted(boolean completed) {
            this.completed = completed;
        }
        
        public int getExitCode() {
            return exitCode;
        }
        
        public void setExitCode(int exitCode) {
            this.exitCode = exitCode;
        }
        
        public Exception getException() {
            return exception;
        }
        
        public void setException(Exception exception) {
            this.exception = exception;
        }
        
        public boolean hasException() {
            return exception != null;
        }
    }
}
