package com.eonmux.cadetcoder.patch;

import java.util.List;

/**
 * Where in a text a hunk's expected lines sit.
 *
 * <h2>Why the line number in a hunk header is a hint</h2>
 *
 * <p>A patch is written against one version of a file and applied to another. Any edit above a hunk
 * moves every line below it, so the numbers in the header are often already wrong when the patch
 * arrives. What locates a hunk is the run of lines it expects to find. The header says where to
 * look first, and the search widens outwards from there, which is what {@code git apply} does.</p>
 *
 * <h2>Why the search is bounded</h2>
 *
 * <p>A hint is only worth following while it is still a hint. A run of lines found thousands of
 * lines from where the patch says it is is not the run the patch meant, it is a coincidence in a
 * file the patch was not written against, and applying a hunk there silently rewrites a part of the
 * file nobody was talking about. So the search gives up past {@link #FURTHEST_A_HUNK_MAY_HAVE_MOVED}
 * lines.</p>
 *
 * <p>Immutable once built, and so safe to share; it reads the lines it was given and never changes
 * them.</p>
 */
final class HunkSearch {

    /**
     * How far either side of its stated line a hunk's lines may be looked for.
     *
     * <p>Generous enough for a file that has been added to and rearranged since the patch was
     * written, and short of the distance at which a match is a coincidence rather than the run of
     * lines the patch meant.</p>
     */
    static final int FURTHEST_A_HUNK_MAY_HAVE_MOVED = 1000;

    private final List<String> lines;

    /**
     * @param lines the text to search, one entry per line without its ending
     */
    HunkSearch(List<String> lines) {
        this.lines = List.copyOf(lines);
    }

    /**
     * The line a hunk says to look at, counted from zero.
     *
     * <h2>Why a hunk that removes nothing counts differently</h2>
     *
     * <p>The old side of a hunk header names the first line the hunk replaces, so a hunk that
     * replaces lines begins at {@code oldStart - 1} counted from zero. A hunk that replaces nothing
     * -- {@code @@ -N,0 +M,k @@} -- has no such line: N is the line the new lines go AFTER, so the
     * index to insert at is N itself. Counted back by one, every insertion would land one line early,
     * and because an empty run of expected lines matches at any index, nothing would notice.</p>
     *
     * @param hunk the hunk
     * @return the index to look at first, within the text
     */
    int hopedFor(PatchedHunk hunk) {
        int line = hunk.before().isEmpty() ? hunk.oldStart() : hunk.oldStart() - 1;
        return Math.min(Math.max(0, line), lines.size());
    }

    /**
     * Where a hunk's expected lines sit in the text.
     *
     * <p>The hoped-for line is tried first, then lines either side of it, widening outwards. That
     * finds the nearest fit rather than the first one from the top, which matters when a file
     * repeats a short run of lines.</p>
     *
     * @param hunk  the hunk
     * @param hoped the index the header points at, as {@link #hopedFor} gives it
     * @return the index of the first expected line, or {@code -1} when it is nowhere near
     */
    int locate(PatchedHunk hunk, int hoped) {
        if (matchesAt(hunk.before(), hoped)) {
            return hoped;
        }
        int furthest = Math.min(lines.size(), FURTHEST_A_HUNK_MAY_HAVE_MOVED);
        for (int away = 1; away <= furthest; away++) {
            if (matchesAt(hunk.before(), hoped - away)) {
                return hoped - away;
            }
            if (matchesAt(hunk.before(), hoped + away)) {
                return hoped + away;
            }
        }
        return -1;
    }

    /**
     * Whether a run of lines appears anywhere in the text.
     *
     * @param wanted the run
     * @return whether it is there; an empty run is never said to be
     */
    boolean contains(List<String> wanted) {
        if (wanted.isEmpty()) {
            return false;
        }
        for (int at = 0; at + wanted.size() <= lines.size(); at++) {
            if (matchesAt(wanted, at)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Why a hunk could not be placed, in a sentence that names it and what it wanted.
     *
     * @param position which hunk of the patch it is, counted from one
     * @param hunk     the hunk
     * @return the reason
     */
    String whyNot(int position, PatchedHunk hunk) {
        if (contains(hunk.after())) {
            return "Hunk " + position + " is already applied: the file already reads as the patch"
                   + " intends.";
        }
        if (contains(hunk.before())) {
            return "Hunk " + position + " expects line " + hunk.oldStart() + ", and the lines it"
                   + " expects are more than " + FURTHEST_A_HUNK_MAY_HAVE_MOVED + " lines away from"
                   + " there. That is not the same run of lines; the patch was written against a"
                   + " different file.";
        }
        String wanted = hunk.before().isEmpty() ? "" : hunk.before().get(0);
        return "Hunk " + position + " does not fit. It expects line " + hunk.oldStart()
               + " to begin \"" + wanted + "\", and no run of those lines is in the file.";
    }

    /** Whether the expected lines sit at exactly this index. */
    private boolean matchesAt(List<String> expected, int at) {
        if (at < 0 || at + expected.size() > lines.size()) {
            return false;
        }
        for (int i = 0; i < expected.size(); i++) {
            if (!lines.get(at + i).equals(expected.get(i))) {
                return false;
            }
        }
        return true;
    }
}
