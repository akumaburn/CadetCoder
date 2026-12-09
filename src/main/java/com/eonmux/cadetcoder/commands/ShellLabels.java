package com.eonmux.cadetcoder.commands;

import dev.tamboui.text.CharWidth;

import java.util.Optional;

/**
 * How the shell shortens a label -- a command, a path, a title -- to the columns it is given, keeping
 * the part that says which one it is.
 *
 * <p>Where {@link ShellColumns} fits any text into a region, these know what kind of text they are
 * cutting: the basename identifies a path, a suffix identifies a filename, a trailing colon belongs
 * to a question rather than to a heading. Measured in columns throughout, for the reasons
 * {@link ShellColumns} gives.</p>
 *
 * <p>Stateless, and so safe to call from any thread.</p>
 */
final class ShellLabels {

    /** The widest a command may be in a result heading, leaving room for the status mark. */
    private static final int COMMAND_COLUMNS = 24;

    /** The widest a title may be in a region heading, leaving room for the position counter. */
    private static final int TITLE_COLUMNS = 40;

    private ShellLabels() {
    }

    /**
     * Fits text into {@code width} columns, keeping the ends that identify it.
     *
     * <p>A right-hand ellipsis is the wrong operation for a path: every file in a project shares its
     * leading directories, so {@code read src/main/java/com/e...} identifies nothing. The
     * informative ends are the verb and the basename, so the middle goes first. Prose has no such
     * shape, and is cut on a word boundary instead of mid-word.</p>
     *
     * <p>Every one of those decisions is taken in columns. Taken in characters, an activity made of
     * wide characters was twice its measured size, so one that had already overrun the line was
     * handed back untouched -- and every cut that was made could fall between the halves of a
     * surrogate pair.</p>
     *
     * @param text     what to fit; newlines are flattened to spaces
     * @param width    the columns available
     * @param ellipsis what marks the cut, in whatever this terminal can draw
     * @return the fitted text
     */
    static String elide(String text, int width, String ellipsis) {
        String flat = text == null ? "" : text.replace('\n', ' ').trim();
        if (width <= 0 || flat.isEmpty()) {
            return "";
        }
        if (CharWidth.of(flat) <= width) {
            return flat;
        }
        String mark = ShellColumns.nz(ellipsis);
        return elidePath(flat, width, mark).orElseGet(() -> elideProse(flat, width, mark));
    }

    /**
     * Fits a path by dropping its middle: the verb and the basename are what identify it.
     *
     * @return the fitted text, or empty when the text is not a path or its ends will not fit
     */
    private static Optional<String> elidePath(String flat, int width, String mark) {
        int slash = flat.lastIndexOf('/');
        if (slash <= 0 || slash >= flat.length() - 1) {
            return Optional.empty();
        }
        int    space    = flat.indexOf(' ');
        String verb     = space > 0 ? flat.substring(0, space + 1) : "";
        String basename = flat.substring(slash + 1);
        String folded   = verb + mark + "/" + basename;
        if (CharWidth.of(folded) <= width) {
            return Optional.of(folded);
        }
        // Still too long: keep the END of the basename. A suffix disambiguates a filename; a prefix
        // does not.
        int keep = width - CharWidth.of(mark);
        if (keep > 0 && keep < CharWidth.of(basename)) {
            return Optional.of(mark + CharWidth.substringByWidthFromEnd(basename, keep));
        }
        return Optional.empty();
    }

    /** Fits prose by cutting it on a word boundary and marking the cut. */
    private static String elideProse(String flat, int width, String mark) {
        int budget = width - CharWidth.of(mark);
        if (budget <= 0) {
            return ShellColumns.clipTo(mark, width);
        }
        String head  = ShellColumns.clipTo(flat, budget);
        int    space = flat.lastIndexOf(' ', head.length());
        String kept  = space > 0 && CharWidth.of(flat.substring(0, space)) > budget / 2
                       ? flat.substring(0, space)
                       : head;
        return kept + mark;
    }

    /**
     * A filesystem path, shortened for a title bar.
     *
     * <p>Home-relative where it can be, and elided from the LEFT when it is still too long: the tail
     * of a path is what identifies it, and truncating the other way leaves every project under the
     * same source root looking identical.</p>
     *
     * @param absolute the path
     * @param home     the user's home directory, replaced by {@code ~}
     * @param max      the most characters to use
     * @return the shortened path, or empty when there is none
     */
    static String shortPath(String absolute, String home, int max) {
        if (absolute == null || absolute.isEmpty()) {
            return "";
        }
        String path = absolute;
        if (home != null && !home.isEmpty() && path.startsWith(home)) {
            path = "~" + path.substring(home.length());
        }
        if (max > 1 && path.length() > max) {
            path = "…" + path.substring(path.length() - (max - 1));
        }
        return path;
    }

    /**
     * A command, cut to the width a result heading gives it.
     *
     * @param command  what was run, or {@code null}
     * @param ellipsis the mark for text that was cut
     * @return the label, empty when there is no command
     */
    static String shortenCommand(String command, String ellipsis) {
        return command == null ? "" : fitWithin(command, COMMAND_COLUMNS, ellipsis);
    }

    /**
     * A region's title, cut to the width its heading gives it.
     *
     * <p>The trailing colon goes because these titles are written to introduce something -- a
     * command's prompt, a section's heading -- and read as a label once they are on a heading of
     * their own.</p>
     *
     * @param text     the title, or {@code null} when nothing named it
     * @param ellipsis the mark for text that was cut
     * @return the title
     */
    static String safeTitle(String text, String ellipsis) {
        return safeTitle(text, TITLE_COLUMNS, ellipsis);
    }

    /**
     * A title for a heading, cut to the columns given.
     *
     * @param text     the title, may be {@code null}
     * @param columns  the widest the title may be
     * @param ellipsis what marks a cut
     * @return the title, without a trailing colon
     */
    static String safeTitle(String text, int columns, String ellipsis) {
        if (text == null) {
            return "Input";
        }
        String trimmed = text.trim();
        if (trimmed.endsWith(":")) {
            // Trimmed again afterwards: a question written "Which file ?:" would otherwise leave
            // the space that stood before the colon sitting at the end of a heading.
            trimmed = trimmed.substring(0, trimmed.length() - 1).trim();
        }
        return fitWithin(trimmed, Math.max(1, columns), ellipsis);
    }

    /**
     * Text cut to a budget of columns, the last of them spent on the ellipsis.
     *
     * <p>By display width, like everything else here. Counting characters instead let a heading of
     * wide characters come out twice the columns it was budgeted, and the part
     * {@link ShellWidgets#sectionTitle} then clipped was the tail -- which is where the position
     * counter is, the one thing on the heading that says which of the results this is.</p>
     *
     * @param text     what to fit, already trimmed
     * @param columns  the budget
     * @param ellipsis the mark for text that was cut
     * @return the text, at most {@code columns} wide
     */
    private static String fitWithin(String text, int columns, String ellipsis) {
        if (CharWidth.of(text) <= columns) {
            return text;
        }
        String mark = ShellColumns.nz(ellipsis);
        return CharWidth.substringByWidth(text, Math.max(0, columns - CharWidth.of(mark))) + mark;
    }
}
