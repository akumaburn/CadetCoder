package com.eonmux.cadetcoder.patch;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Finding where a hunk's expected lines sit in a file.
 *
 * <p>Locks the header arithmetic (a pure insertion counts from the line it goes after), the
 * nearest-fit search outward from that line, its distance limit, and the reasons given when a hunk
 * cannot be placed.</p>
 */
class HunkSearchTest {

    private static final List<String> FILE = List.of("a", "b", "c", "d", "e");

    @Test
    void aHunkThatReplacesLinesIsLookedForOneBeforeItsOldStart() {
        HunkSearch  search = new HunkSearch(FILE);
        PatchedHunk hunk   = new PatchedHunk(3, 3, List.of("c"), List.of("C"));

        int hoped = search.hopedFor(hunk);

        assertThat(hoped).isEqualTo(2);
    }

    @Test
    void aHunkThatOnlyInsertsIsLookedForAtItsOldStart() {
        HunkSearch  search = new HunkSearch(FILE);
        PatchedHunk hunk   = new PatchedHunk(3, 4, List.of(), List.of("new"));

        int hoped = search.hopedFor(hunk);

        assertThat(hoped).isEqualTo(3);
    }

    @Test
    void theHopedForLineIsHeldInsideTheFile() {
        HunkSearch search = new HunkSearch(FILE);

        int beyond = search.hopedFor(new PatchedHunk(99, 99, List.of("x"), List.of("y")));
        int before = search.hopedFor(new PatchedHunk(0, 0, List.of("x"), List.of("y")));

        assertThat(beyond).isEqualTo(FILE.size());
        assertThat(before).isZero();
    }

    @Test
    void theNearestFitWinsOverTheFirstFromTheTop() {
        HunkSearch  search = new HunkSearch(List.of("x", "a", "y", "y", "y", "a", "z"));
        PatchedHunk hunk   = new PatchedHunk(5, 5, List.of("a"), List.of("A"));

        int found = search.locate(hunk, 4);

        assertThat(found).isEqualTo(5);
    }

    @Test
    void aHunkThatHasMovedIsFoundWhereItNowIs() {
        HunkSearch  search = new HunkSearch(FILE);
        PatchedHunk hunk   = new PatchedHunk(1, 1, List.of("d", "e"), List.of("D", "E"));

        int found = search.locate(hunk, 0);

        assertThat(found).isEqualTo(3);
    }

    @Test
    void aHunkFurtherAwayThanTheLimitIsNotFound() {
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < HunkSearch.FURTHEST_A_HUNK_MAY_HAVE_MOVED + 10; i++) {
            lines.add("filler " + i);
        }
        lines.add("target");
        HunkSearch  search = new HunkSearch(lines);
        PatchedHunk hunk   = new PatchedHunk(1, 1, List.of("target"), List.of("TARGET"));

        int found = search.locate(hunk, 0);

        assertThat(found).isEqualTo(-1);
    }

    @Test
    void anEmptyRunIsNeverSaidToBeContained() {
        HunkSearch search = new HunkSearch(FILE);

        assertThat(search.contains(List.of())).isFalse();
        assertThat(search.contains(List.of("b", "c"))).isTrue();
        assertThat(search.contains(List.of("c", "b"))).isFalse();
    }

    @Test
    void aHunkAlreadyAppliedIsSaidToBe() {
        HunkSearch  search = new HunkSearch(List.of("a", "B", "c"));
        PatchedHunk hunk   = new PatchedHunk(2, 2, List.of("b"), List.of("B"));

        String reason = search.whyNot(1, hunk);

        assertThat(reason).isEqualTo(
                "Hunk 1 is already applied: the file already reads as the patch intends.");
    }

    @Test
    void aHunkThatFitsNowhereNamesTheLineItExpected() {
        HunkSearch  search = new HunkSearch(FILE);
        PatchedHunk hunk   = new PatchedHunk(2, 2, List.of("q"), List.of("r"));

        String reason = search.whyNot(2, hunk);

        assertThat(reason).isEqualTo("Hunk 2 does not fit. It expects line 2 to begin \"q\", and"
                                     + " no run of those lines is in the file.");
    }

    @Test
    void aHunkWhoseLinesAreTooFarAwaySaysSo() {
        HunkSearch  search = new HunkSearch(FILE);
        PatchedHunk hunk   = new PatchedHunk(2, 2, List.of("e"), List.of("E"));

        String reason = search.whyNot(3, hunk);

        assertThat(reason).startsWith("Hunk 3 expects line 2, and the lines it expects are more than "
                                      + HunkSearch.FURTHEST_A_HUNK_MAY_HAVE_MOVED);
    }
}
