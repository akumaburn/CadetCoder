package com.eonmux.cadetcoder.commands;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The files a list of {@code multiread} path arguments names. */
class GlobExpansionTest {

    @TempDir
    Path project;

    private String originalWorkingDir;

    @BeforeEach
    void setUp() throws Exception {
        originalWorkingDir = System.getProperty("user.dir");
        System.setProperty("user.dir", project.toAbsolutePath().toString());
        Files.createDirectories(project.resolve("src"));
        Files.writeString(project.resolve("src/b.java"), "b\n");
        Files.writeString(project.resolve("src/a.java"), "a\n");
        Files.writeString(project.resolve("src/notes.md"), "n\n");
    }

    @AfterEach
    void tearDown() {
        System.setProperty("user.dir", originalWorkingDir);
    }

    @Test
    void aLiteralPathIsPassedOnAsWritten() {
        GlobExpansion expansion = GlobExpansion.of(List.of("does/not/exist.txt"));

        assertThat(expansion.resolved()).containsExactly("does/not/exist.txt");
        assertThat(expansion.unmatched()).isEmpty();
    }

    @Test
    void aGlobIsExpandedInSortedOrder() {
        GlobExpansion expansion = GlobExpansion.of(List.of("src/*.java"));

        assertThat(expansion.resolved()).containsExactly("src/a.java", "src/b.java");
    }

    @Test
    void aFileNamedTwiceIsReadOnce() {
        GlobExpansion expansion = GlobExpansion.of(List.of("src/a.java", "src/*.java"));

        assertThat(expansion.resolved()).containsExactly("src/a.java", "src/b.java");
    }

    @Test
    void aGlobThatMatchesNothingIsRecordedAsUnmatched() {
        GlobExpansion expansion = GlobExpansion.of(List.of("src/*.py"));

        assertThat(expansion.resolved()).isEmpty();
        assertThat(expansion.unmatched()).containsExactly("src/*.py");
    }

    @Test
    void aMalformedGlobMatchesNothingRatherThanFailing() {
        GlobExpansion expansion = GlobExpansion.of(List.of("src/[*.java"));

        assertThat(expansion.unmatched()).containsExactly("src/[*.java");
    }

    @Test
    void theWalkStartsAtTheLongestDirectoryWithoutAwildcard() {
        assertThat(GlobExpansion.literalPrefix("src/main/**/*.java")).isEqualTo("src/main");
    }
}
