package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.util.Set;

/**
 * Which lines of a file one {@code read} shows.
 *
 * @param limit  how many lines to show
 * @param offset the first line to show, counting from one
 */
record ReadRange(int limit, int offset) {

    /** How much of a file a read returns when the caller does not say. */
    static final int DEFAULT_LIMIT = 2000;

    /** Where a read starts when the caller does not say; line numbers are 1-based. */
    static final int DEFAULT_OFFSET = 1;

    /** The options that take a value. */
    static final Set<String> VALUE_OPTIONS = Set.of("-l", "--limit", "-o", "--offset");

    private static final Set<String> LIMIT_OPTIONS  = Set.of("-l", "--limit");
    private static final Set<String> OFFSET_OPTIONS = Set.of("-o", "--offset");

    private static final String PARSING = "Argument parsing";

    /**
     * Reads the range from the options after the path, warning about each argument that cannot be
     * used and using the default in its place.
     *
     * @param args the argument vector, the path first
     * @param log  where the options read and the arguments ignored are recorded
     * @return the range
     */
    static ReadRange parse(String[] args, LoggingCommandSupport log) {
        int limit  = DEFAULT_LIMIT;
        int offset = DEFAULT_OFFSET;
        for (int i = 1; i < args.length; i++) {
            String  token    = args[i];
            boolean hasValue = i + 1 < args.length;
            if (token == null) {
                continue;
            }
            if (LIMIT_OPTIONS.contains(token) && hasValue) {
                limit = optionValue("limit", args[++i], DEFAULT_LIMIT, log);
            } else if (OFFSET_OPTIONS.contains(token) && hasValue) {
                offset = optionValue("offset", args[++i], DEFAULT_OFFSET, log);
            } else {
                warnAboutIgnored(args[0], token, log);
            }
        }
        return new ReadRange(limit, offset);
    }

    /** The first line to show, counting from one. */
    int firstLine() {
        return Math.max(1, offset);
    }

    /**
     * The last line to show, which may lie past the end of the file.
     *
     * <p>Widened, so a large valid offset and limit clamp instead of overflowing to a negative int,
     * which would show nothing.</p>
     */
    long lastLine() {
        return (long) firstLine() + limit - 1;
    }

    /**
     * The value of {@code --limit} or {@code --offset}, or its default when the value is not a
     * positive integer.
     *
     * @param name     the option's name, as the warnings spell it
     * @param raw      the value as given
     * @param fallback the option's default
     * @param log      where the value used is recorded
     * @return the value to use
     */
    private static int optionValue(String name, String raw, int fallback, LoggingCommandSupport log) {
        try {
            int value = Integer.parseInt(raw);
            if (value <= 0) {
                OutputFormatter.printWarning("Invalid " + name + " value: " + value + ". Using default: " + fallback);
                value = fallback;
            }
            log.logStep("Setting line " + name, String.valueOf(value));
            return value;
        } catch (NumberFormatException e) {
            OutputFormatter.printWarning("Invalid " + name + " format: " + raw + ". Using default: " + fallback);
            return fallback;
        }
    }

    /**
     * Warns that an argument is ignored, and why.
     *
     * <p>An extra positional is almost always a second FILE. Dropped without a word, "read a.java
     * b.java" silently reads only a.java, and the caller believes it has seen both.
     * The warning names the command that actually reads several files.</p>
     */
    private static void warnAboutIgnored(String targetPath, String token, LoggingCommandSupport log) {
        if (VALUE_OPTIONS.contains(token)) {
            OutputFormatter.printWarning("Option " + token + " requires a value. Ignoring.");
            log.logWarning(PARSING, "Missing value for option: " + token);
        } else if (token.startsWith("-")) {
            OutputFormatter.printWarning("Unknown option: " + token + ". Ignoring.");
            log.logWarning(PARSING, "Unknown option: " + token);
        } else {
            OutputFormatter.printWarning("read takes ONE file; ignoring extra argument: " + token);
            OutputFormatter.printInfo("To read several files in one call, use: multiread "
                    + targetPath + " " + token + " ...");
            log.logWarning(PARSING, "Ignored extra positional: " + token);
        }
    }
}
