package com.eonmux.cadetcoder.ai.parsing;

import com.eonmux.cadetcoder.util.CommandLineTokenizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * How the text of a {@code job start} becomes the commands it runs.
 *
 * <h2>Why every reader of that text asks here</h2>
 *
 * <p>{@code job} runs the lines it finds, {@code ActionRun} screens the same invocation before
 * dispatching it, and the action parser decides how a model's line is split into arguments. Each
 * of them has to arrive at the same commands, or the line that was screened is not the line that
 * ran. So the rules for options, for several commands in one action, and for a {@code job start}
 * written again in front of each line, are stated once.</p>
 */
public final class JobStartLine {

    /**
     * The subcommand one action with several commands to start is dispatched as.
     *
     * <p>Not for typing: a line typed at the prompt holds one command. {@link #argvFor} produces
     * it when the text after {@code start} holds a command on each of several lines.</p>
     */
    public static final String START_EACH = "start-each";

    private JobStartLine() {
    }

    /**
     * What one {@code job start} invocation asked for.
     *
     * @param command     the shell command line, joined as it will be run
     * @param description what the caller said it is for, or {@code null}
     */
    public record Started(String command, String description) {
    }

    /** @return whether this subcommand is one that runs something */
    public static boolean starts(String subcommand) {
        return "start".equalsIgnoreCase(subcommand) || "run".equalsIgnoreCase(subcommand);
    }

    /** @return {@code args} without its first token */
    public static String[] rest(String[] args) {
        return Arrays.copyOfRange(args, 1, args.length);
    }

    /**
     * Reads the {@code job start} options off the front of its arguments; see
     * {@code JobCommand.read}.
     *
     * @param args everything after {@code start}
     * @return what was asked for
     */
    public static Started read(String[] args) {
        String  description = null;
        int     first       = 0;
        boolean optionsGoOn = true;
        while (optionsGoOn && args != null && first < args.length) {
            String token  = args[first];
            String inline = describedInline(token);
            if ("--".equals(token)) {
                first++;
                optionsGoOn = false;
            } else if (("--description".equals(token) || "-d".equals(token)) && first + 1 < args.length) {
                description = args[first + 1];
                first += 2;
            } else if (inline != null) {
                // The inline form, read here rather than by a pass over the whole line: expanding
                // every `-d=` in the argument list would also expand the ones inside the command
                // about to run.
                description = inline;
                first++;
            } else {
                optionsGoOn = false;
            }
        }
        List<String> commandParts = args == null ? List.of() : Arrays.asList(args).subList(first, args.length);
        return new Started(String.join(" ", commandParts).trim(), description);
    }

    /**
     * The description a token carries, when it is the inline form of the description option.
     *
     * @param token one argument, before the shell command begins
     * @return what it says the job is for, or {@code null} when it is not that option
     */
    private static String describedInline(String token) {
        for (String flag : List.of("--description=", "-d=")) {
            if (token.startsWith(flag)) {
                return token.substring(flag.length());
            }
        }
        return null;
    }

    /**
     * The argument list a {@code job} action should be dispatched with; see
     * {@code JobCommand.argvFor}.
     *
     * @param rawLine     the whole argument line, as the model wrote it
     * @param description what the action said the job is for, or {@code null}
     * @return the argv to dispatch, empty when there is nothing to dispatch
     */
    public static List<String> argvFor(String rawLine, String description) {
        String line = rawLine == null ? "" : rawLine.trim();
        if (line.isEmpty()) {
            return List.of();
        }
        String[] split = line.split("\\s+", 2);
        if (!starts(split[0])) {
            return List.of(CommandLineTokenizer.tokenize(line));
        }
        List<String> commands = commandsIn(split.length < 2 ? "" : split[1].trim());
        if (commands.size() > 1) {
            return startEachArgv(commands, description);
        }
        return startArgv(commands.isEmpty() ? "" : commands.get(0), description);
    }

    /**
     * The commands the text after {@code start} holds, one per non-blank line.
     *
     * @param text the text after {@code start}
     * @return each line's command, without a {@code job start} written in front of it
     */
    private static List<String> commandsIn(String text) {
        List<String> commands = new ArrayList<>();
        for (String written : text.split("\\R")) {
            String command = withoutJobStart(written.trim());
            if (!command.isEmpty()) {
                commands.add(command);
            }
        }
        return commands;
    }

    /**
     * The argv of one action that starts several jobs.
     *
     * @param commands    one command line per job, each with its own optional options
     * @param description what the action said each job is for, or {@code null}
     * @return {@link #START_EACH}, the description when there is one, then the command lines
     */
    private static List<String> startEachArgv(List<String> commands, String description) {
        List<String> argv = new ArrayList<>();
        argv.add(START_EACH);
        if (description != null && !description.isBlank()) {
            argv.add("-d");
            argv.add(description);
        }
        argv.addAll(commands);
        return List.copyOf(argv);
    }

    /**
     * One line of a several-job action without a {@code job start} written in front of it.
     *
     * @param written one line, trimmed
     * @return the line from its options or command onwards
     */
    private static String withoutJobStart(String written) {
        String[] words = written.split("\\s+", 3);
        if (words.length == 3 && "job".equals(words[0]) && starts(words[1])) {
            return words[2].trim();
        }
        return written;
    }

    /**
     * The argv of one {@code job start}.
     *
     * @param rest        the text after {@code start}: options, then the command
     * @param description what the action said the job is for, or {@code null}
     * @return {@code start}, the description when there is one, then the command as written
     */
    public static List<String> startArgv(String rest, String description) {
        Described described = Described.peeled(rest, description);
        List<String> argv = new ArrayList<>();
        argv.add("start");
        if (described.description() != null && !described.description().isBlank()) {
            argv.add("-d");
            argv.add(described.description());
        }
        if (!described.command().isEmpty()) {
            argv.add(described.command());
        }
        return List.copyOf(argv);
    }

    /**
     * A command with the description options written in front of it taken off.
     *
     * @param description what the job is for, or {@code null}
     * @param command     the command, exactly as it was written
     */
    private record Described(String description, String command) {

        /**
         * Takes the description options off the front of a line as tokens; what is left is the
         * command, kept exactly as it was written.
         *
         * @param rest        options, then the command
         * @param description what to use when the line gives no description
         * @return the description and the command
         */
        static Described peeled(String rest, String description) {
            String command = rest;
            String said    = description;
            while (command.startsWith("-d ") || command.startsWith("--description ")) {
                String   after  = command.substring(command.indexOf(' ') + 1).trim();
                String[] tokens = CommandLineTokenizer.tokenize(after);
                if (tokens.length == 0) {
                    break;
                }
                said = tokens[0];
                // Past the value, however it was quoted, without re-splitting what follows it.
                int consumed = after.startsWith("\"") || after.startsWith("'")
                               ? after.indexOf(after.charAt(0), 1) + 1
                               : said.length();
                command = consumed <= 0 ? "" : after.substring(consumed).trim();
            }
            return new Described(said, command);
        }
    }
}
