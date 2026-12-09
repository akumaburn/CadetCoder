package com.eonmux.cadetcoder.commands;

import java.util.Optional;
import java.util.Set;

/**
 * The arguments a model's action has to carry before its command is worth dispatching.
 *
 * <p>{@code grep} is deliberately absent from the path checks: its first positional is the search
 * pattern, and its path is an option. An {@code edit} is driven by its REQUEST, which is all of
 * argv joined into one sentence, so a blank one is refused as a blank request rather than as a
 * blank path.</p>
 *
 * <p>Thread-safe: it holds no state.</p>
 */
final class ActionArgumentRules {

    /** The commands that can do nothing at all without an argument. */
    private static final Set<String> NEED_AN_ARGUMENT =
            Set.of("read", "write", "edit", "grep", "find", "search", "glob");

    private ActionArgumentRules() {
    }

    /**
     * What is wrong with an action's arguments, if anything.
     *
     * @param command   the command; never {@code null}
     * @param arguments its arguments; may be {@code null}
     * @return why the command cannot be dispatched as written, or empty when it can
     */
    static Optional<String> problemWith(String command, String[] arguments) {
        boolean none = arguments == null || arguments.length == 0;
        if (NEED_AN_ARGUMENT.contains(command) && none) {
            return Optional.of(command + " command requires at least one argument");
        }
        return none ? Optional.empty() : Optional.ofNullable(problemWithGiven(command, arguments));
    }

    /** What is wrong with arguments that are there, or {@code null} when nothing is. */
    private static String problemWithGiven(String command, String[] arguments) {
        return switch (command) {
            // grep takes one positional pattern plus optional --path/--include/--exclude OPTIONS,
            // so a valid grep is exactly the pattern, present and non-empty.
            case "grep" -> blank(arguments[0]) ? "grep command requires a non-empty search pattern"
                                               : null;
            case "write" -> arguments.length < 2
                            ? "write command requires at least two arguments: file and content"
                            : null;
            case "edit" -> blank(arguments[0]) ? "edit command requires a non-empty edit request"
                                               : null;
            case "read", "find" -> blank(arguments[0])
                                   ? "File path cannot be empty for " + command + " command"
                                   : null;
            default -> null;
        };
    }

    private static boolean blank(String argument) {
        return argument == null || argument.trim().isEmpty();
    }
}
