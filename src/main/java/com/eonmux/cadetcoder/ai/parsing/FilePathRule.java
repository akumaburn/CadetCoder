package com.eonmux.cadetcoder.ai.parsing;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Which actions need a file to work on, and whether one has been given.
 *
 * <h2>Why one class holds this</h2>
 *
 * <p>Four parsers need this rule, and private copies of it drift apart. The same reply is then
 * judged differently depending on which strategy happens to parse it: {@code multiread} without a
 * path refused by one parser and accepted by another, or an action whose path arrives under
 * {@code filename} reported as needing inference while {@link ParsedAction#getFilePath()} -- the
 * method the dispatcher calls before running it -- reads that path without difficulty. A verdict
 * that depends on the notation the model chose is not a verdict about the action.</p>
 *
 * <h2>Why the question is the dispatcher's question</h2>
 *
 * <p>Whether an action names a file is answered by asking what the dispatcher will read, rather than
 * by a list of spellings kept alongside it. A list of three or four keys that misses
 * {@code filename}, {@code files} or {@code paths} reports an action the dispatcher would run with a
 * perfectly good path as having none.</p>
 */
public final class FilePathRule {

    /**
     * The commands that mean nothing without a file.
     *
     * <p>{@code multiread} and {@code multiedit} are here for the same reason as the rest: an
     * action of either kind with no path at all cannot be run. Both carry their paths under keys
     * the path lookup already knows, so nothing has to be said about their plural shape.</p>
     */
    private static final Set<String> NEEDS_A_PATH = new LinkedHashSet<>(Arrays.asList(
            "read", "write", "edit", "multiedit", "multiread", "analyze", "explain"));

    private FilePathRule() {
    }

    /**
     * Whether this command cannot be run without a file to run it on.
     *
     * @param command the command name, in any case
     * @return whether an action for it must name a file
     */
    public static boolean requiresPath(String command) {
        return command != null && NEEDS_A_PATH.contains(command.trim().toLowerCase(Locale.ROOT));
    }

    /**
     * Whether these parameters name a file the dispatcher would be able to use.
     *
     * @param parameters the action's parameters, whatever the model called them
     * @return whether a usable path is among them
     */
    public static boolean isSatisfiedBy(Map<String, Object> parameters) {
        return ParsedAction.filePathIn(parameters) != null;
    }
}
