package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * What one {@code multiread} call asked for: the paths, and the budgets that bound the batch.
 *
 * @param paths         the path arguments, trimmed, in order; globs as written
 * @param limit         lines per file
 * @param offset        the first line to read in each file, counting from one
 * @param maxFiles      how many files the batch may read
 * @param maxTotalLines how many lines the whole batch may emit
 */
record MultiReadOptions(List<String> paths, int limit, int offset, int maxFiles, int maxTotalLines) {

    /** The options a value follows. */
    static final Set<String> VALUE_OPTIONS =
            Set.of("-l", "--limit", "-o", "--offset", "--max-files", "--max-total-lines");

    /** The long name of each short option, so a value is stored under one name. */
    private static final Map<String, String> LONG_NAMES = Map.of("-l", "--limit", "-o", "--offset");

    /**
     * @param paths         the path arguments, trimmed, in order; globs as written
     * @param limit         lines per file
     * @param offset        the first line to read in each file, counting from one
     * @param maxFiles      how many files the batch may read
     * @param maxTotalLines how many lines the whole batch may emit
     */
    MultiReadOptions {
        paths = List.copyOf(paths);
    }

    /**
     * Reads the options from an argument vector, reporting the first one that is wrong.
     *
     * @param args  the argument vector, with {@code --flag=value} already split in two
     * @param usage the command's usage, shown after an unknown option
     * @return the options, or empty when a value was missing or unparseable, or an option unknown
     */
    static Optional<MultiReadOptions> parse(String[] args, String usage) {
        Map<String, Integer> values = new HashMap<>();
        List<String>         paths  = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            String token = args[i];
            if (token == null) {
                continue;
            }
            if (VALUE_OPTIONS.contains(token)) {
                Integer value = positiveValue(args, ++i, token);
                if (value == null) {
                    return Optional.empty();
                }
                values.put(LONG_NAMES.getOrDefault(token, token), value);
            } else if (token.startsWith("-") && token.length() > 1) {
                OutputFormatter.printError("Unknown option: " + token);
                OutputFormatter.printInfo("Usage:");
                OutputFormatter.printInfo("  " + usage);
                return Optional.empty();
            } else if (!token.trim().isEmpty()) {
                paths.add(token.trim());
            }
        }
        return Optional.of(withDefaults(paths, values));
    }

    /** The options given, with each one not given at its default. */
    private static MultiReadOptions withDefaults(List<String> paths, Map<String, Integer> values) {
        return new MultiReadOptions(paths,
                values.getOrDefault("--limit", MultiReadCommand.DEFAULT_LIMIT),
                values.getOrDefault("--offset", 1),
                values.getOrDefault("--max-files", MultiReadCommand.DEFAULT_MAX_FILES),
                values.getOrDefault("--max-total-lines", MultiReadCommand.DEFAULT_MAX_TOTAL_LINES));
    }

    /** Reads a positive integer option value, reporting and returning {@code null} when invalid. */
    private static Integer positiveValue(String[] args, int index, String flag) {
        if (index >= args.length) {
            OutputFormatter.printError("Option " + flag + " requires a value");
            return null;
        }
        try {
            int value = Integer.parseInt(args[index].trim());
            if (value <= 0) {
                OutputFormatter.printError(flag + " must be greater than 0, got: " + args[index]);
                return null;
            }
            return value;
        } catch (NumberFormatException e) {
            OutputFormatter.printError("Invalid value for " + flag + ": '" + args[index] + "'");
            return null;
        }
    }
}
