package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.CommandOutputVisibility;

import java.util.Locale;
import java.util.Objects;

/**
 * How {@link ActionLoopGuard} tells one action, and one result, from another.
 *
 * <p>An action's identity is its command plus every argument, normalized so that different
 * spellings of one path ({@code ./src/Foo.java} and {@code src/Foo.java}) are one action rather than
 * two. Arguments are never lower-cased, because paths are case-sensitive. A result is kept only as a
 * fingerprint, because command output can hold file contents and the guard has no business
 * retaining them.</p>
 *
 * <p>Thread-safe: it holds no state.</p>
 */
final class ActionSignature {

    /** Separates the command from its arguments inside a signature. Never occurs in real input. */
    static final char COMMAND_SEPARATOR = '\u0000';

    /** Separates arguments from each other inside a signature. Never occurs in real input. */
    private static final char ARGUMENT_SEPARATOR = '\u0001';

    /** Maximum number of output characters folded into an outcome fingerprint. */
    private static final int OUTPUT_FINGERPRINT_LIMIT = 8192;

    private ActionSignature() {
    }

    /**
     * The identity of an action.
     *
     * @param command the command name
     * @param args    its arguments (may be {@code null})
     * @return an opaque signature string
     */
    static String of(String command, String[] args) {
        StringBuilder signature = new StringBuilder(command.trim().toLowerCase(Locale.ROOT));
        signature.append(COMMAND_SEPARATOR);
        if (args != null) {
            for (String arg : args) {
                signature.append(normalizeArgument(arg)).append(ARGUMENT_SEPARATOR);
            }
        }
        return signature.toString();
    }

    /**
     * Normalizes one argument: collapses whitespace and canonicalizes path-ish spellings.
     *
     * @param arg the raw argument (may be {@code null})
     * @return the normalized form, never {@code null}
     */
    static String normalizeArgument(String arg) {
        if (arg == null) {
            return "";
        }
        String normalized = arg.trim().replaceAll("\\s+", " ");
        if (normalized.isEmpty()) {
            return "";
        }
        normalized = normalized.replace('\\', '/');
        while (normalized.startsWith("./")) {
            normalized = normalized.substring(2);
        }
        normalized = normalized.replaceAll("/{2,}", "/");
        if (normalized.length() > 1 && normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    /**
     * Fingerprints what an action produced: only a hash of the normalized, capped output is kept.
     *
     * @param result what the action reported
     * @param output what it produced (may be {@code null})
     * @return the fingerprint
     */
    static String outcome(ActionLoopGuard.Result result, String output) {
        String normalized = output == null ? "" : output.trim().replaceAll("\\s+", " ");
        if (normalized.length() > OUTPUT_FINGERPRINT_LIMIT) {
            normalized = normalized.substring(0, OUTPUT_FINGERPRINT_LIMIT);
        }
        String status = result == ActionLoopGuard.Result.SUCCEEDED ? "ok" : "fail";
        return status + ":" + Objects.hash(normalized);
    }

    /**
     * Renders an action the way a user would type it, for messages.
     *
     * <p>Cut by the same rule as every other display line: the label rides in the messages that tell
     * the user a command has already run, and the command that most often has is a write, whose
     * arguments are a whole file.</p>
     *
     * @param command the command name
     * @param args    its arguments (may be {@code null})
     * @return a readable one-line rendering
     */
    static String describe(String command, String[] args) {
        StringBuilder text = new StringBuilder(command.trim());
        if (args != null) {
            for (String arg : args) {
                String value = arg == null ? "" : arg.trim();
                text.append(' ');
                if (value.isEmpty() || value.contains(" ")) {
                    text.append('"').append(value).append('"');
                } else {
                    text.append(value);
                }
            }
        }
        return CommandOutputVisibility.compactArguments(text.toString());
    }

    /**
     * Renders a stored signature back into readable form, for messages.
     *
     * @param signature a signature made by {@link #of}
     * @return the command and its normalized arguments, separated by spaces
     */
    static String labelOf(String signature) {
        return signature.replace(COMMAND_SEPARATOR, ' ').replace(ARGUMENT_SEPARATOR, ' ').trim();
    }
}
