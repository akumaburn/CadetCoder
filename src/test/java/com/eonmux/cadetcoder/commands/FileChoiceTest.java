package com.eonmux.cadetcoder.commands;

import org.junit.Test;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * How a numbered list of files is shown, and how an answer to it is read.
 */
public class FileChoiceTest {

    private static final List<Path> CANDIDATES =
            List.of(Paths.get("src/A.java"), Paths.get("src/B.java"), Paths.get("test/B.java"));

    @Test
    public void listsEveryCandidateNumberedFromOneUnderTheHeading() {
        String listing = FileChoice.numbered("Found multiple files:\n", CANDIDATES);

        assertThat(listing).isEqualTo("Found multiple files:\n"
                                      + "1. " + CANDIDATES.get(0) + "\n"
                                      + "2. " + CANDIDATES.get(1) + "\n"
                                      + "3. " + CANDIDATES.get(2) + "\n");
    }

    @Test
    public void listsNoMoreCandidatesThanTheLimit() {
        String listing = FileChoice.numbered("Heading\n", CANDIDATES, 2);

        assertThat(listing).isEqualTo("Heading\n1. " + CANDIDATES.get(0) + "\n2. " + CANDIDATES.get(1) + "\n");
    }

    @Test
    public void aNumberPicksTheCandidateItNumbers() {
        assertThat(FileChoice.pick(CANDIDATES, "2")).contains(CANDIDATES.get(1));
    }

    @Test
    public void aNumberOutsideTheListPicksNothing() {
        assertThat(FileChoice.pick(CANDIDATES, "0")).isEmpty();
        assertThat(FileChoice.pick(CANDIDATES, "4")).isEmpty();
    }

    @Test
    public void aNumberIsNeverReadAsAPathEvenWhenOnlyAPathCouldMatch() {
        List<Path> numberedNames = List.of(Paths.get("docs/10"));

        assertThat(FileChoice.pick(numberedNames, "10")).isEmpty();
    }

    @Test
    public void aPathPicksTheFirstCandidateItEndsWith() {
        assertThat(FileChoice.pick(CANDIDATES, "B.java")).contains(CANDIDATES.get(1));
    }

    @Test
    public void aPathPicksTheCandidateItEquals() {
        assertThat(FileChoice.pick(CANDIDATES, CANDIDATES.get(2).toString())).contains(CANDIDATES.get(2));
    }

    @Test
    public void anAnswerNamingNoCandidatePicksNothing() {
        assertThat(FileChoice.pick(CANDIDATES, "C.java")).isEmpty();
    }

    @Test
    public void readsOnlyWholeNumbersAsNumbers() {
        assertThat(FileChoice.numberIn("3")).hasValue(3);
        assertThat(FileChoice.numberIn("three")).isEmpty();
        assertThat(FileChoice.numberIn("99999999999")).isEmpty();
    }

    @Test
    public void readsAStoredListOfPathsBack() {
        List<Object> stored = new ArrayList<>(CANDIDATES);

        assertThat(FileChoice.pathsIn(stored)).containsExactlyElementsOf(CANDIDATES);
    }

    @Test
    public void readsAnythingButAListOfPathsAsNoCandidates() {
        List<Object> mixed = new ArrayList<>();
        mixed.add(Paths.get("A.java"));
        mixed.add("B.java");

        assertThat(FileChoice.pathsIn(null)).isEmpty();
        assertThat(FileChoice.pathsIn("not a list")).isEmpty();
        assertThat(FileChoice.pathsIn(mixed)).isEmpty();
    }

    @Test
    public void theCandidatesReadBackCannotBeChanged() {
        List<Path> read = FileChoice.pathsIn(new ArrayList<>(CANDIDATES));

        assertThatThrownBy(() -> read.add(Paths.get("C.java")))
                .isInstanceOf(UnsupportedOperationException.class);
    }
}
