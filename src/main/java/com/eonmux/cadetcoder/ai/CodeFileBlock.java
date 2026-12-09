package com.eonmux.cadetcoder.ai;


/**
 * A file as it is shown to a model: named, fenced, and cut to the configured line allowance.
 *
 * <h2>Why a file is cut by lines here</h2>
 *
 * <p>{@code context.maxLinesPerFile} is how a user says how much of any one file is worth putting
 * in front of a model. Without this cut a file goes in whole, however long, and the only thing
 * that removes any of it is the cut to the token budget, which cuts the finished prompt at a
 * character count -- so an oversized file does not lose its own tail, it takes everything after it
 * with it, silently.</p>
 *
 * <p>The cut is announced and it names the file. A model shown the first stretch of a file with
 * no sign that there is more concludes the file ends there, and writes an edit against a class it
 * believes it has read.</p>
 *
 * <p>Stateless and thread-safe.</p>
 */
final class CodeFileBlock {

    private CodeFileBlock() {
    }

    /**
     * @param filename  the file's name as the model should see it
     * @param content   the file's content
     * @param allowance {@code context.maxLinesPerFile}: the lines a file may show
     * @return the formatted file, cut to the configured line allowance if it was longer
     */
    static String format(String filename, String content, int allowance) {
        return "File: " + filename + "\n```\n" + withinLineAllowance(filename, content, allowance)
               + "\n```";
    }

    /**
     * @param filename  the file's name
     * @param content   the file's content, or {@code null}
     * @param allowance {@code context.maxLinesPerFile}: the lines a file may show
     * @return whether the block shows all of it
     */
    static boolean showsAllOf(String filename, String content, int allowance) {
        return content == null || withinLineAllowance(filename, content, allowance).equals(content);
    }

    /**
     * The leading lines of a file, as many as {@code context.maxLinesPerFile} allows.
     *
     * <p>An allowance of zero or less is no allowance to keep: it means the file goes in whole.</p>
     *
     * @param filename the file being shown, named in the note when there is one
     * @param content  the file's content
     * @return the content, or its first lines followed by a note saying what was left out
     */
    private static String withinLineAllowance(String filename, String content, int allowance) {
        if (content == null || content.isEmpty()) {
            return "";
        }
        int lines = lineCount(content);
        if (allowance <= 0 || lines <= allowance) {
            return content;
        }
        int cut = 0;
        for (int shown = 0; shown < allowance; shown++) {
            cut = content.indexOf('\n', cut) + 1;
        }
        return content.substring(0, cut)
               + "[" + (lines - allowance) + " further lines of " + filename + " are not shown.]";
    }

    /** @return the lines in {@code content}, a last line without a line break counted */
    private static int lineCount(String content) {
        int lines = content.endsWith("\n") ? 0 : 1;
        for (int at = 0; at < content.length(); at++) {
            if (content.charAt(at) == '\n') {
                lines++;
            }
        }
        return lines;
    }
}
