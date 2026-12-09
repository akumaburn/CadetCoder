package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import com.eonmux.cadetcoder.config.Configuration;
import org.junit.jupiter.api.Test;

import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.Paths;

import static org.assertj.core.api.Assertions.assertThat;

/** Where a grep looks: the root its arguments name, what it prunes, and what its globs admit. */
class GrepScopeTest {

    private static final Path START = Paths.get("/project").toAbsolutePath();

    private static final ProjectTreeWalk TREE_WALK = new ProjectTreeWalk(new Configuration().getIndexing());

    private static PathMatcher glob(String glob) {
        return FileSystems.getDefault().getPathMatcher("glob:" + glob);
    }

    private static GrepScope aScope(String includeGlob, String excludeGlob) {
        return new GrepScope(START, Integer.MAX_VALUE, includeGlob,
                             includeGlob == null ? null : glob(includeGlob),
                             excludeGlob == null ? null : glob(excludeGlob));
    }

    @Test
    void theRootIsReadFromEitherSpellingOfThePathOption() {
        assertThat(GrepScope.rootNamedIn(new String[] {"foo", "-p", "src"})).isEqualTo("src");
        assertThat(GrepScope.rootNamedIn(new String[] {"foo", "--path", "docs"})).isEqualTo("docs");
        assertThat(GrepScope.rootNamedIn(new String[] {"foo", "--path=lib"})).isEqualTo("lib");
    }

    @Test
    void theLastPathOptionWinsAndNothingAfterDoubleDashCounts() {
        assertThat(GrepScope.rootNamedIn(new String[] {"-p", "a", "--path=b", "--", "-p", "c"}))
                .isEqualTo("b");
    }

    @Test
    void noPathOptionOrABlankOneMeansTheWorkingDirectory() {
        assertThat(GrepScope.rootNamedIn(new String[] {"foo"})).isNull();
        assertThat(GrepScope.rootNamedIn(new String[] {"foo", "-p", " "})).isNull();
        assertThat(GrepScope.rootNamedIn(new String[] {"foo", "-p"})).isNull();
        assertThat(GrepScope.rootNamedIn(null)).isNull();
    }

    @Test
    void theStartDirectoryIsNeverPrunedEvenWhenHidden() {
        Path hiddenStart = Paths.get("/project/.github").toAbsolutePath();
        GrepScope scope = new GrepScope(hiddenStart, Integer.MAX_VALUE, null, null, null);

        assertThat(scope.prunes(hiddenStart, TREE_WALK)).isFalse();
    }

    @Test
    void hiddenAndBuildDirectoriesBelowTheStartArePruned() {
        GrepScope scope = aScope(null, null);

        assertThat(scope.prunes(START.resolve(".git"), TREE_WALK)).isTrue();
        assertThat(scope.prunes(START.resolve("node_modules"), TREE_WALK)).isTrue();
        assertThat(scope.prunes(START.resolve("src"), TREE_WALK)).isFalse();
    }

    @Test
    void aDirectoryTheIncludeGlobNamesIsSearchedAfterAll() {
        GrepScope named    = aScope(".github/**", null);
        GrepScope wildcard = aScope("**/*.yml", null);

        assertThat(named.prunes(START.resolve(".github"), TREE_WALK)).isFalse();
        assertThat(wildcard.prunes(START.resolve(".github"), TREE_WALK)).isTrue();
    }

    @Test
    void theGlobsAdmitWhatIncludeMatchesAndExcludeDoesNot() {
        GrepScope scope = aScope("*.java", "*Test.java");

        assertThat(scope.globsAdmit(Paths.get("Main.java"))).isTrue();
        assertThat(scope.globsAdmit(Paths.get("MainTest.java"))).isFalse();
        assertThat(scope.globsAdmit(Paths.get("notes.txt"))).isFalse();
        assertThat(aScope(null, null).globsAdmit(Paths.get("anything"))).isTrue();
    }
}
