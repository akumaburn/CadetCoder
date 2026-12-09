package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.util.CommandLineTokenizer;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * One command line of a script, read the way it would be typed at the interactive prompt.
 *
 * <p>Empty lines and comments are not commands. The comment test is applied to the TRIMMED line:
 * testing the raw line would dispatch an indented {@code "  # note"} as a command.</p>
 *
 * <p>The line is tokenized quote-aware and whitespace-tolerant. A plain {@code split(" ")} produces
 * an EMPTY first token whenever a line contains two consecutive spaces ({@code "read  a.java"}
 * becomes argv {@code ["", "a.java"]}, so the path is dropped), and a bare {@code split("\\s+")}
 * shreds quoted arguments ({@code grep "class Foo"} becomes two arguments). A leading {@code /} on
 * the command name is accepted, so a script line can be written exactly as it is typed at the
 * prompt.</p>
 *
 * @param text        the line, trimmed
 * @param commandName the command it names, without a leading {@code /}
 * @param arguments   the arguments after the name
 */
public record ScriptLine(String text, String commandName, List<String> arguments) {

    /** Copies the arguments, so the line cannot change after it was read. */
    public ScriptLine {
        arguments = List.copyOf(arguments);
    }

    /**
     * Reads one line of a script.
     *
     * @param line the line as it stands in the file
     * @return the command on it, or empty for an empty line, a comment, or a line with no token
     */
    public static Optional<ScriptLine> parse(String line) {
        String trimmed = line.trim();
        if (trimmed.isEmpty() || trimmed.startsWith("#")) {
            return Optional.empty();
        }
        String[] tokens = CommandLineTokenizer.tokenize(trimmed);
        if (tokens.length == 0) {
            return Optional.empty();
        }
        String name = tokens[0].startsWith("/") && tokens[0].length() > 1
                      ? tokens[0].substring(1)
                      : tokens[0];
        return Optional.of(new ScriptLine(trimmed, name,
                                          Arrays.asList(Arrays.copyOfRange(tokens, 1, tokens.length))));
    }

    /**
     * The arguments as an array, the form a command is run with.
     *
     * @return a new array holding the arguments
     */
    public String[] argumentArray() {
        return arguments.toArray(new String[0]);
    }
}
