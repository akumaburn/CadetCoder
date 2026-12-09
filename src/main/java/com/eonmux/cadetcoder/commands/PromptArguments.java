package com.eonmux.cadetcoder.commands;

import java.util.ArrayList;
import java.util.List;

/**
 * What a {@code prompt} invocation asks for, each part resolved exactly once.
 *
 * @param action      the action named, or {@code list} when none is
 * @param promptName  the prompt named, or {@code ""} when none is
 * @param content     the {@code -c} value, or {@code null}
 * @param contentFile the {@code -f} value, or {@code null}
 */
record PromptArguments(String action, String promptName, String content, String contentFile) {

    /** Default action when none is supplied. */
    private static final String DEFAULT_ACTION = "list";

    /**
     * Reads the arguments of one invocation.
     *
     * <p>The first non-option token is the action, the second non-option token is
     * the prompt name (so the name may appear before or after options). When an
     * option (-c/--content, -f/--file) is seen, the very next token is consumed as
     * its VALUE unconditionally, even if that value itself starts with "-"; this
     * stops a content/path value that looks like a flag from being mis-parsed.
     * An unknown flag is ignored so it is not mistaken for a positional value.
     *
     * @param args the arguments; {@code null} entries are skipped
     * @return what they ask for
     */
    static PromptArguments parse(String[] args) {
        List<String> positionals = new ArrayList<>();
        String       content     = null;
        String       contentFile = null;

        for (int i = 0; i < args.length; i++) {
            String  arg       = args[i];
            boolean isContent = arg != null && (arg.equals("-c") || arg.equals("--content"));
            boolean isFile    = arg != null && (arg.equals("-f") || arg.equals("--file"));
            if ((isContent || isFile) && i + 1 < args.length) {
                i++;
                content     = isContent ? args[i] : content;
                contentFile = isFile ? args[i] : contentFile;
            } else if (arg != null && !arg.startsWith("-")) {
                positionals.add(arg);
            }
        }

        return new PromptArguments(positional(positionals, 0, DEFAULT_ACTION),
                                   positional(positionals, 1, ""), content, contentFile);
    }

    private static String positional(List<String> positionals, int index, String absent) {
        return index < positionals.size() ? positionals.get(index) : absent;
    }
}
