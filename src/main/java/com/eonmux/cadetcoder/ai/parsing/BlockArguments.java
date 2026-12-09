package com.eonmux.cadetcoder.ai.parsing;


import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * How the payload of an ACTION block is read into parameters: as {@code key=value} pairs when every
 * part of it is one, and otherwise as the command line of the command it will be dispatched to.
 */
final class BlockArguments {

    /** The spelling a key must have for the {@code key=value, key=value} form to apply. */
    private static final Pattern KEY_PATTERN = Pattern.compile("[A-Za-z_][A-Za-z0-9_.-]*");

    private BlockArguments() {}

    /**
     * Reads a payload into parameters.
     *
     * @param argsStr the payload, trimmed
     * @param command the verb the block named
     * @return a fresh, mutable map of the parameters; empty when the payload is
     */
    static Map<String, Object> read(String argsStr, String command) {
        Map<String, Object> parameters = new HashMap<>();
        // Replayed entry by entry in the order they were read, so the map iterates exactly as one
        // filled while reading the line does.
        readInOrder(argsStr, command).forEach(parameters::put);
        return parameters;
    }

    private static Map<String, Object> readInOrder(String argsStr, String command) {
        if (argsStr.isEmpty()) {
            return Map.of();
        }
        // A multi-line payload is always positional: the "key=value, key=value" form is single-line
        // by construction, and treating a multi-line body as pairs would shred file content.
        if (!isShellStyle(argsStr) && !argsStr.contains("\n") && everyPartIsAPair(argsStr)) {
            return pairsIn(argsStr);
        }
        // Read as the command it will be DISPATCHED to, not as the word the model wrote. The two
        // differ for every synonym, and ActionArguments writes the argv from the canonical one -- so
        // `list src -R` was read into arg0/arg1 by the default arm and then written by the `ls` arm,
        // which looks for a path and a recursive flag and found neither. The action dispatched with
        // no arguments at all, listed the wrong directory, and reported success.
        return ActionParameters.fromPositional(argsStr, CommandAliases.canonicalize(command));
    }

    /** Whether the payload reads as a shell line: it quotes, or it carries an option. */
    private static boolean isShellStyle(String argsStr) {
        return argsStr.contains("\"") || argsStr.contains("'")
               || argsStr.contains(" -") || argsStr.startsWith("-")
               || argsStr.matches(".*\\s+--\\w+.*");
    }

    /**
     * <h2>Why a bare comma is not enough to read the payload as pairs</h2>
     * The key/value form is {@code key=value, key=value}: every comma separates one pair from the
     * next. A payload where only the first part is a pair is prose with a comma in it, and
     * {@link #pairsIn} drops every part it cannot split -- so
     * {@code message=fix: nulls, and empties} committed with the message {@code fix: nulls}. The
     * payload is read as pairs only when each part is one, and falls back to positional otherwise.
     */
    private static boolean everyPartIsAPair(String argsStr) {
        if (!argsStr.contains(",")) {
            return false;
        }
        for (String part : argsStr.split(",", -1)) {
            int equals = part.indexOf('=');
            if (equals <= 0 || !KEY_PATTERN.matcher(part.substring(0, equals).trim()).matches()) {
                return false;
            }
        }
        return true;
    }

    /**
     * Each {@code key=value} part, its value read as a number where it is one. A quoted value never
     * reaches here: a payload with a quote in it is a shell line.
     */
    private static Map<String, Object> pairsIn(String argsStr) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        for (String pair : argsStr.split(",")) {
            String[] keyValue = pair.split("=", 2);
            if (keyValue.length == 2) {
                parameters.put(keyValue[0].trim(), numberOrText(keyValue[1].trim()));
            }
        }
        return parameters;
    }

    private static Object numberOrText(String value) {
        try {
            if (value.contains(".")) {
                return Double.parseDouble(value);
            }
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return value;
        }
    }
}
