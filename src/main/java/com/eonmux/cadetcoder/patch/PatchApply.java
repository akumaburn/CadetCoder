package com.eonmux.cadetcoder.patch;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Putting the hunks of a patch into a text.
 *
 * <h2>Where a hunk goes</h2>
 *
 * <p>{@link HunkSearch} finds each hunk by the lines it expects, starting from the line its header
 * names. A hunk that did have to move says how far, the way {@code git apply} does.</p>
 *
 * <h2>Why nothing is applied in part</h2>
 *
 * <p>A file with three of four hunks in it is a state nobody wrote and nobody asked for, and the
 * caller cannot tell from the result which three went in. Every hunk is placed, or the text comes
 * back unchanged with the reason.</p>
 *
 * <h2>Why the file's own line endings survive</h2>
 *
 * <p>A patch is read with its line endings taken off, because a diff written on Windows and a diff
 * written anywhere else describe the same change. The file being patched is the one whose endings
 * have to survive it: comparing its lines with the carriage returns still on them would match no
 * hunk at all, and rewriting it with bare newlines would show up as every line changed in the next
 * diff.</p>
 *
 * <p>Stateless and thread-safe.</p>
 */
public final class PatchApply {

    /** The two line endings a text file is written with. */
    private static final String LF   = "\n";
    private static final String CRLF = "\r\n";

    private PatchApply() {
    }

    /**
     * What happened to a patch.
     *
     * @param applied        whether every hunk went in
     * @param text           the new text when it did, {@code null} when it did not
     * @param reason         why it did not, or {@code null} when it did
     * @param alreadyApplied whether the text already reads as the patch intended
     * @param offsets        one sentence per hunk that went in somewhere other than the line its
     *                       header named, in the order the patch stated them
     */
    public record Result(boolean applied, String text, String reason, boolean alreadyApplied,
                         List<String> offsets) {

        public Result {
            offsets = List.copyOf(offsets);
        }

        static Result changed(String text, List<String> offsets) {
            return new Result(true, text, null, false, offsets);
        }

        static Result refused(String reason) {
            return new Result(false, null, reason, false, List.of());
        }

        static Result alreadyApplied(String reason) {
            return new Result(false, null, reason, true, List.of());
        }
    }

    /**
     * Applies every hunk to a text.
     *
     * @param text  the text as it stands, or {@code null} for an empty one
     * @param hunks the changes to make, in the order the patch stated them
     * @return the new text, or the reason it could not be made
     */
    public static Result to(String text, List<PatchedHunk> hunks) {
        String original = text == null ? "" : text;
        if (hunks == null || hunks.isEmpty()) {
            return Result.changed(original, List.of());
        }

        List<String> lines = linesOf(original);
        // Every hunk is located in the ORIGINAL lines, and the replacements are collected as spans
        // to cut out. Searching the text as it grows would move later hunks by the length of
        // earlier ones, and a hunk written against the original would then be looked for in the
        // wrong place.
        Placements placements = new Placements(new HunkSearch(lines));
        for (int i = 0; i < hunks.size(); i++) {
            Optional<Result> refusal = placements.place(i + 1, hunks.get(i));
            if (refusal.isPresent()) {
                return refusal.get();
            }
        }
        return Result.changed(rebuilt(lines, placements.all(), original), placements.offsets());
    }

    /**
     * One hunk, where in the original text it was found, and which hunk of the patch it is.
     *
     * @param position which hunk of the patch this is, counted from one, so that a refusal can
     *                 name it the way the patch's reader would
     */
    private record Placement(int position, int at, PatchedHunk hunk) {

        /** The index just past the last line this hunk replaces. */
        int end() {
            return at + hunk.before().size();
        }
    }

    /** The hunks placed so far, in patch order, and the moves any of them had to make. */
    private static final class Placements {

        private final HunkSearch      search;
        private final List<Placement> placed  = new ArrayList<>();
        private final List<String>    offsets = new ArrayList<>();

        Placements(HunkSearch search) {
            this.search = search;
        }

        /**
         * Finds where one hunk goes and records it there.
         *
         * @param position which hunk of the patch it is, counted from one
         * @param hunk     the hunk
         * @return why the patch cannot be applied, or empty when the hunk was placed
         */
        Optional<Result> place(int position, PatchedHunk hunk) {
            int hoped = search.hopedFor(hunk);
            int at    = search.locate(hunk, hoped);
            if (at < 0) {
                String reason = search.whyNot(position, hunk);
                return Optional.of(search.contains(hunk.after()) ? Result.alreadyApplied(reason)
                                                                 : Result.refused(reason));
            }
            String clash = clashWith(at, position);
            if (clash != null) {
                return Optional.of(Result.refused(clash));
            }
            if (at != hoped) {
                offsets.add("Hunk " + position + " applied at line " + (at + 1) + " (offset "
                            + (at - hoped) + " lines).");
            }
            placed.add(new Placement(position, at, hunk));
            return Optional.empty();
        }

        /**
         * Why a hunk cannot go where it was found, given the hunks placed before it.
         *
         * <h2>Why two hunks may not share a line</h2>
         *
         * <p>Each hunk is located on its own, and the new text is then built by walking the
         * placements once from the top of the file. Two hunks whose spans overlap, or that resolve
         * in the opposite order to the one the patch states, would send that walk backwards: lines
         * between them written twice or dropped altogether, and the file changed in ways no hunk
         * described while the result reported that the patch applied. Checking only the placement
         * before this one is enough, because every earlier one has already been checked against its
         * own predecessor.</p>
         *
         * @return the reason, or {@code null} when the hunk may go there
         */
        private String clashWith(int at, int position) {
            if (placed.isEmpty()) {
                return null;
            }
            Placement last = placed.get(placed.size() - 1);
            if (at >= last.end()) {
                return null;
            }
            if (at < last.at()) {
                return "Hunk " + position + " was found at line " + (at + 1) + ", above hunk "
                       + last.position() + " at line " + (last.at() + 1) + ". The hunks of a patch"
                       + " have to run down the file in the order the patch states them.";
            }
            return "Hunk " + position + " was found at line " + (at + 1) + ", inside the lines hunk "
                   + last.position() + " replaces (lines " + (last.at() + 1) + " to " + last.end()
                   + "). Two hunks cannot change the same lines.";
        }

        List<Placement> all() {
            return List.copyOf(placed);
        }

        List<String> offsets() {
            return List.copyOf(offsets);
        }
    }

    /**
     * The text with each placed hunk's lines swapped for its replacement.
     *
     * <h2>Why the last hunk can move the end of the file</h2>
     *
     * <p>Whether the last line has a newline after it is part of what the file is, and the only
     * hunk that can change it is one whose replacement reaches the end. Re-imposing the original's
     * ending on the result would leave a patch that adds or removes the final newline applying
     * cleanly and changing nothing. A hunk whose patch carried no {@code \ No newline at end of
     * file} marker says nothing about the ending, so the file keeps its own.</p>
     *
     * @param lines      the original text's lines
     * @param placements where each hunk goes, top of the file first
     * @param original   the original text, whose line ending and final newline are kept
     */
    private static String rebuilt(List<String> lines, List<Placement> placements, String original) {
        String        ending       = endingOf(original);
        StringBuilder built        = new StringBuilder();
        int           at           = 0;
        boolean       newlineAtEnd = original.isEmpty() || original.endsWith(LF);

        for (Placement placement : placements) {
            for (; at < placement.at(); at++) {
                built.append(lines.get(at)).append(ending);
            }
            for (String line : placement.hunk().after()) {
                built.append(line).append(ending);
            }
            at = placement.end();
            if (at == lines.size() && placement.hunk().speaksOfFinalNewline()) {
                newlineAtEnd = !placement.hunk().afterEndsWithoutNewline();
            }
        }
        for (; at < lines.size(); at++) {
            built.append(lines.get(at)).append(ending);
        }

        if (!newlineAtEnd && built.length() >= ending.length()) {
            built.setLength(built.length() - ending.length());
        }
        return built.toString();
    }

    /**
     * Which line ending to write the result with.
     *
     * <p>The majority of what the file already uses, so that a file with one stray ending in it is
     * tidied towards the one it is written in rather than the other way about. A file with no line
     * endings at all has nothing to preserve and gets the ordinary one.</p>
     */
    private static String endingOf(String text) {
        int newlines        = 0;
        int carriageReturns = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) != '\n') {
                continue;
            }
            newlines++;
            if (i > 0 && text.charAt(i - 1) == '\r') {
                carriageReturns++;
            }
        }
        return carriageReturns > 0 && carriageReturns * 2 >= newlines ? CRLF : LF;
    }

    /**
     * The text as lines, without their line endings and without the empty line a trailing newline
     * leaves behind.
     *
     * <p>The carriage return of a CRLF file comes off here because a hunk read out of a patch never
     * has one: left on, every line of such a file would differ from the line the patch expected, so
     * no hunk would ever match and every patch would be refused as not fitting.</p>
     */
    private static List<String> linesOf(String text) {
        if (text.isEmpty()) {
            return new ArrayList<>();
        }
        List<String> lines = new ArrayList<>();
        for (String line : text.split(LF, -1)) {
            lines.add(line.endsWith("\r") ? line.substring(0, line.length() - 1) : line);
        }
        if (lines.get(lines.size() - 1).isEmpty() && text.endsWith(LF)) {
            lines.remove(lines.size() - 1);
        }
        return lines;
    }
}
