package com.eonmux.cadetcoder.commands;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Why an edit's OLD text is not in the file, said in enough detail to be acted on.
 *
 * <h2>Why "not found" is not enough</h2>
 *
 * <p>A report of {@code String not found:} and the first fifty characters of the text looked for
 * tells the model what it already knows. What it does not know is what is actually there, and such
 * a message does not distinguish "the indentation is one space out" from "that line is gone". So
 * the model guesses again, and again, re-reading the file in between, spending a request on each
 * guess at the same block.</p>
 *
 * <h2>What the answer carries instead</h2>
 *
 * <p>A sentence naming how the file differs from what was asked for, and then the file's own lines
 * at the place the edit was aiming at, verbatim. A model given the exact text can copy it; a model
 * given a count of characters can only guess again.</p>
 *
 * <h2>Why the file's text is quoted rather than the difference described</h2>
 *
 * <p>Describing it ("the indentation differs") still leaves the model to reconstruct the line, and
 * reconstructing the line from memory is the thing that failed. The quoted lines are the answer,
 * not a hint towards it.</p>
 *
 * <h2>How the place is found when the first line is wrong</h2>
 *
 * <p>Found only by the edit's first line, a first line wrong by a single character is reported as
 * text that is not in the file at all: {@code ├── init.sql} written for the line
 * {@code └── init.sql} is told the text "may be in a different file", and a request goes on reading
 * the file again. So the place is also found by the file's line closest to the edit's first line,
 * and then by a later line of the edit that the file holds once. A short line is never used for either, because short lines resemble too many others.</p>
 */
final class UnmatchedEdit {

    /** Most lines of the file quoted back, however many the edit asked for. */
    private static final int MOST_LINES_QUOTED = 40;

    /** Longest quoted block, in characters, whatever the line count. */
    private static final int MOST_CHARACTERS_QUOTED = 4000;

    /** Shortest line, stripped, that can locate the place by resemblance or on its own. */
    private static final int SHORTEST_LOCATING_LINE = 8;

    /** Most characters of a line that may differ, as a share of its length, for it to be close. */
    private static final double MOST_DIFFERENCE_SHARE = 0.15;

    /** Longest line compared for resemblance; a longer one is not compared at all. */
    private static final int LONGEST_COMPARED_LINE = 500;

    /** Largest file searched for a close line, in lines. */
    private static final int MOST_LINES_COMPARED = 20_000;

    /**
     * Where the edit was aiming, and what to say about how it was found.
     *
     * @param line  the line the quotation starts at, counting from zero
     * @param found the sentences that say how the place was found, each opened by a space; empty
     *              when the edit's first line occurs once and there is nothing to add
     */
    private record Place(int line, String found) {
    }

    private UnmatchedEdit() {
    }

    /**
     * Says why {@code wanted} is not in {@code content}, and what is there instead.
     *
     * @param content what the file holds
     * @param wanted  the OLD text the edit looked for
     * @return one message, ready to be shown and to be read by a model
     */
    static String reasonItDidNotMatch(String content, String wanted) {
        if (content == null || wanted == null || wanted.isEmpty()) {
            return "The text to replace was empty, so there was nothing to look for.";
        }
        List<String> asked = linesOf(wanted);
        String       first = firstMeaningfulLine(asked);
        if (first == null) {
            return "The text to replace is nothing but whitespace, which is never searched for.";
        }
        List<String>    held  = linesOf(content);
        String          why   = howTheFileDiffers(content, wanted);
        Optional<Place> place = placeAimedAt(held, asked, first);
        if (place.isEmpty()) {
            return why + " No line of the file matches even the first line of it, ignoring "
                   + "indentation, so that text is not in this file: it may have been changed "
                   + "already, or it may be in a different file.";
        }
        return why + place.get().found()
               + "\nThe file's own lines there, as read shows them: everything after the bar is "
               + "the line exactly, to copy into OLD:\n"
               + quoted(held, place.get().line(), asked.size());
    }

    /**
     * Finds the place an edit was aiming at.
     *
     * @param held  every line of the file
     * @param asked every line of the edit's text
     * @param first the edit's first line with something on it, stripped
     * @return the place and how it was found, or empty when nothing locates it
     */
    private static Optional<Place> placeAimedAt(List<String> held, List<String> asked,
                                                String first) {
        List<Integer> where = whereThatLineIs(held, first);
        if (where.isEmpty()) {
            return placeWithoutTheFirstLine(held, asked, first);
        }
        String found = where.size() > 1
                ? " Its first line occurs " + where.size()
                  + " times in the file; the first of them is quoted below."
                : "";
        return Optional.of(new Place(where.get(0), found));
    }

    /**
     * Finds the place an edit was aiming at when no line of the file is its first line.
     *
     * @param held  every line of the file
     * @param asked every line of the edit's text
     * @param first the edit's first line with something on it, stripped
     * @return the place and how it was found, or empty when nothing locates it
     */
    private static Optional<Place> placeWithoutTheFirstLine(List<String> held, List<String> asked,
                                                            String first) {
        int closest = closestLine(held, first);
        if (closest >= 0) {
            String line = held.get(closest);
            int    column = indentation(line) + firstDifference(line.strip(), first) + 1;
            return Optional.of(new Place(closest, " No line of the file is its first line exactly. "
                    + "The closest is line " + (closest + 1) + ", which first differs from it at "
                    + "column " + column + "."));
        }
        for (int at = firstMeaningfulIndex(asked) + 1; at < asked.size(); at++) {
            String later = asked.get(at).strip();
            if (later.length() < SHORTEST_LOCATING_LINE) {
                continue;
            }
            List<Integer> found = whereThatLineIs(held, later);
            if (found.size() == 1) {
                int start = Math.max(0, found.get(0) - at);
                return Optional.of(new Place(start, " Its first line is not in the file, but its "
                        + "line " + (at + 1) + " is: line " + (found.get(0) + 1) + " of the file. "
                        + "The file's lines from where the text would start are quoted below."));
            }
        }
        return Optional.empty();
    }

    /**
     * The line of the file most like {@code wanted}, when one is close enough to be the line meant.
     *
     * @param held   every line of the file
     * @param wanted the line to look for, stripped
     * @return the index of the closest line, or {@code -1} when none is close
     */
    private static int closestLine(List<String> held, String wanted) {
        if (wanted.length() < SHORTEST_LOCATING_LINE || wanted.length() > LONGEST_COMPARED_LINE
            || held.size() > MOST_LINES_COMPARED) {
            return -1;
        }
        int best     = -1;
        int bestCost = Integer.MAX_VALUE;
        for (int line = 0; line < held.size(); line++) {
            String candidate = held.get(line).strip();
            int    longer    = Math.max(candidate.length(), wanted.length());
            int    allowed   = (int) Math.floor(longer * MOST_DIFFERENCE_SHARE);
            if (candidate.length() < SHORTEST_LOCATING_LINE
                || candidate.length() > LONGEST_COMPARED_LINE
                || Math.abs(candidate.length() - wanted.length()) > allowed) {
                continue;
            }
            int cost = editDistance(candidate, wanted, Math.min(allowed, bestCost - 1));
            if (cost >= 0) {
                best     = line;
                bestCost = cost;
            }
        }
        return best;
    }

    /**
     * The number of single-character changes that turn one text into the other, when it is small.
     *
     * @param a     one text
     * @param b     the other
     * @param limit the largest distance of interest
     * @return the distance, or {@code -1} when it is larger than {@code limit}
     */
    private static int editDistance(String a, String b, int limit) {
        if (limit < 0) {
            return -1;
        }
        int[] previous = new int[b.length() + 1];
        int[] current  = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            previous[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            current[0] = i;
            int rowLeast = current[0];
            for (int j = 1; j <= b.length(); j++) {
                int replace = previous[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1);
                current[j] = Math.min(replace, Math.min(previous[j], current[j - 1]) + 1);
                rowLeast   = Math.min(rowLeast, current[j]);
            }
            if (rowLeast > limit) {
                return -1;
            }
            int[] swap = previous;
            previous = current;
            current  = swap;
        }
        return previous[b.length()] <= limit ? previous[b.length()] : -1;
    }

    /** @return the index of the first character at which the two texts differ */
    private static int firstDifference(String a, String b) {
        int shorter = Math.min(a.length(), b.length());
        for (int at = 0; at < shorter; at++) {
            if (a.charAt(at) != b.charAt(at)) {
                return at;
            }
        }
        return shorter;
    }

    /** @return how many whitespace characters open the line */
    private static int indentation(String line) {
        int at = 0;
        while (at < line.length() && Character.isWhitespace(line.charAt(at))) {
            at++;
        }
        return at;
    }

    /**
     * The one sentence that names the difference.
     *
     * <p>Ordered by how cheaply the reader can act on it. Line endings and spacing are single,
     * mechanical corrections; anything else is a line that genuinely says something different, and
     * is left to the quoted text to show.</p>
     *
     * @param content what the file holds
     * @param wanted  the OLD text the edit looked for
     * @return a sentence, ending in a full stop
     */
    private static String howTheFileDiffers(String content, String wanted) {
        if (withUnixEndings(content).contains(withUnixEndings(wanted))) {
            return "The text is in the file, but the line endings differ: one side uses CRLF and "
                   + "the other LF.";
        }
        if (withEachLineStripped(content).contains(withEachLineStripped(wanted))) {
            return "The text is in the file, but the spacing at the start or end of its lines is "
                   + "not what OLD says it is.";
        }
        return "The text to replace is not in the file as it was written.";
    }

    /**
     * The file's lines at one place, bounded, numbered as {@code read} numbers them.
     *
     * <p>This message reaches the reader inside a failure the transcript indents, so a line quoted
     * bare lost the one thing it was quoted for: where its own indentation starts.</p>
     *
     * @param held  every line of the file
     * @param from  the line the quotation starts at, counting from zero
     * @param count how many lines the edit asked for
     * @return the lines, each on its own, ending in a newline
     */
    private static String quoted(List<String> held, int from, int count) {
        StringBuilder block = new StringBuilder();
        int           last  = Math.min(held.size(), from + Math.min(count, MOST_LINES_QUOTED));
        for (int line = from; line < last; line++) {
            if (block.length() + held.get(line).length() > MOST_CHARACTERS_QUOTED) {
                block.append("... the rest is left out; read the file for it\n");
                break;
            }
            block.append(ReadCommand.numberedLine(line + 1, held.get(line)));
        }
        return block.toString();
    }

    /**
     * Where a line appears in the file, compared without its indentation.
     *
     * <p>Indentation is exactly what the reader most often has wrong, so matching on it here would
     * report "not in this file" for the case this method exists to locate.</p>
     *
     * @param held    every line of the file
     * @param wanted  the line to look for, already stripped
     * @return the indices of the lines that match, in order
     */
    private static List<Integer> whereThatLineIs(List<String> held, String wanted) {
        List<Integer> found = new ArrayList<>();
        for (int line = 0; line < held.size(); line++) {
            if (held.get(line).strip().equals(wanted)) {
                found.add(line);
            }
        }
        return found;
    }

    /**
     * @param lines the lines of the text to replace
     * @return the first line with something on it, stripped, or {@code null} when there is none
     */
    private static String firstMeaningfulLine(List<String> lines) {
        int at = firstMeaningfulIndex(lines);
        return at < 0 ? null : lines.get(at).strip();
    }

    /**
     * @param lines the lines of the text to replace
     * @return the index of the first line with something on it, or {@code -1} when there is none
     */
    private static int firstMeaningfulIndex(List<String> lines) {
        for (int at = 0; at < lines.size(); at++) {
            if (!lines.get(at).isBlank()) {
                return at;
            }
        }
        return -1;
    }

    /** @return the text split into lines, keeping empty ones */
    private static List<String> linesOf(String text) {
        return List.of(text.split("\n", -1));
    }

    /** @return the text with every CRLF turned into a bare newline */
    private static String withUnixEndings(String text) {
        return text.replace("\r\n", "\n");
    }

    /** @return the text with the whitespace at both ends of every line removed */
    private static String withEachLineStripped(String text) {
        StringBuilder stripped = new StringBuilder();
        for (String line : withUnixEndings(text).split("\n", -1)) {
            stripped.append(line.strip()).append('\n');
        }
        return stripped.toString();
    }
}
