package com.eonmux.cadetcoder.commands;

import java.util.Set;

/**
 * What one {@code notebookedit} invocation asked for.
 *
 * @param path        the notebook as the caller named it
 * @param cellId      the cell to change, or for an insert the cell to insert after
 * @param source      the new source given as arguments, its words joined by single spaces
 * @param mode        {@code replace}, {@code insert} or {@code delete}, as typed
 * @param type        the cell type asked for, or {@code null} when none was
 * @param interactive whether the source is to be typed in rather than taken from the arguments
 */
record NotebookEditRequest(String path, String cellId, String source, String mode, String type,
                           boolean interactive) {

    private static final Set<String> TYPE_FLAGS        = Set.of("-t", "--type");
    private static final Set<String> MODE_FLAGS        = Set.of("-m", "--mode");
    private static final Set<String> INTERACTIVE_FLAGS = Set.of("-i", "--interactive");

    /**
     * Whether an argument vector begins with the two things every edit needs: a notebook and a
     * cell id.
     *
     * @param args the arguments
     * @return {@code true} when there are at least two and the first is not {@code null}
     */
    static boolean namesNotebookAndCell(String[] args) {
        return args.length >= 2 && args[0] != null;
    }

    /**
     * Reads an argument vector whose first two tokens are the notebook and the cell id.
     *
     * <p>Every later token that is not an option is a word of the new source. A {@code null} token
     * stands for nothing and is skipped.</p>
     *
     * @param args the arguments, at least two of them, with any {@code --flag=value} already split
     * @return the request; the mode is {@code replace} when none was given
     * @throws IllegalArgumentException when {@code --type} or {@code --mode} is the last token and
     *                                  so has no value; the message names the flag
     */
    static NotebookEditRequest parse(String[] args) {
        StringBuilder source      = new StringBuilder();
        String        mode        = "replace";
        String        type        = null;
        boolean       interactive = false;
        for (int at = 2; at < args.length; at++) {
            String token = args[at];
            if (token == null) {
                continue;
            }
            if (TYPE_FLAGS.contains(token)) {
                type = valueAfter(args, at);
                at++;
            } else if (MODE_FLAGS.contains(token)) {
                mode = valueAfter(args, at);
                at++;
            } else if (INTERACTIVE_FLAGS.contains(token)) {
                interactive = true;
            } else {
                source.append(source.length() > 0 ? " " : "").append(token);
            }
        }
        return new NotebookEditRequest(args[0], args[1], source.toString(), mode, type, interactive);
    }

    /** Whether the cell type asked for, if any, is one the notebook format allows. */
    boolean hasValidType() {
        return type == null || NotebookCells.isValidType(type);
    }

    private static String valueAfter(String[] args, int flagAt) {
        if (flagAt + 1 >= args.length) {
            throw new IllegalArgumentException("Flag " + args[flagAt] + " requires a value");
        }
        return args[flagAt + 1];
    }
}
