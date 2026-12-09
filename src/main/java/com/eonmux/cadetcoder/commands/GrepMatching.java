package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.OutputFormatter;

/**
 * What counts as a match on a line, and how much of it is worth recording.
 *
 * <h2>Why the output shape is part of the matching rule</h2>
 *
 * <p>A run that will only print a file name or a count never shows a highlighted line, so the
 * offsets inside each match are collected only when something will use them. Deciding that at print
 * time instead means every line of every result is matched a second time for offsets that are then
 * thrown away.</p>
 *
 * <h2>Why "shows lines" is a separate question from "highlights them"</h2>
 *
 * <p>Gating {@code -A}, {@code -B} and {@code -C} on the highlighting answer loses them under
 * {@code -v}, which suppresses highlighting -- nothing on a line selected for NOT matching is worth
 * picking out -- but prints lines like any other run, so the surrounding lines it asked for would be
 * read, dropped, and never mentioned again. That is the shape most in need of them: what is
 * interesting about a line that does not match is usually the lines that do.</p>
 *
 * @param invertMatch whether a line matches by NOT matching
 * @param countOnly   whether only the number of matches per file will be shown
 * @param filesOnly   whether only the names of matching files will be shown
 * @param context     how many lines either side of a match the run asked for
 */
record GrepMatching(boolean invertMatch, boolean countOnly, boolean filesOnly, GrepContext context) {

    GrepMatching {
        context = context == null ? GrepContext.NONE : context;
    }

    /** Whether the offsets within a matching line are worth collecting. */
    boolean highlights() {
        return !invertMatch && showsLines();
    }

    /** Whether any line of a file is printed, which is what makes its neighbours worth keeping. */
    boolean showsLines() {
        return !countOnly && !filesOnly;
    }

    /**
     * How much of the surroundings this run keeps.
     *
     * <p>Nothing, for a run that shows no lines. A count and a file listing report one number and
     * one name, so lines kept for them would be read, held and thrown away. Asked of whether lines
     * are shown rather than of whether they are highlighted, because an inverted match shows lines
     * without highlighting them and had its {@code -A}, {@code -B} and {@code -C} discarded.</p>
     *
     * @return the lines to keep either side of each match
     */
    GrepContext keptContext() {
        return showsLines() ? context : GrepContext.NONE;
    }

    /**
     * The same run with {@code --count} dropped when {@code --files-with-matches} was also given.
     *
     * @param log where the conflict is recorded
     * @return a run that asks for one output shape
     */
    GrepMatching withOneOutputShape(LoggingCommandSupport log) {
        if (!countOnly || !filesOnly) {
            return this;
        }
        log.logWarning("validateParameters", "Both count-only and files-only options specified");
        OutputFormatter.printWarning("Both --count and --files-with-matches options specified");
        OutputFormatter.printInfo("Using --files-with-matches option (showing file names only)");
        return new GrepMatching(invertMatch, false, true, context);
    }
}
