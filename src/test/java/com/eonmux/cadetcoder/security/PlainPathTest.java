package com.eonmux.cadetcoder.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Paths on a command line that name their file plainly.
 */
class PlainPathTest {

    @TempDir
    Path here;

    @Test
    void aRelativePathIsResolvedFromTheDirectoryGiven() {
        assertThat(PlainPath.resolve("a/b.sh", here)).isEqualTo(here.resolve("a/b.sh").toAbsolutePath());
    }

    @Test
    void aPathWithAClimbNamesNothing() {
        assertThat(PlainPath.resolve("../b.sh", here)).isNull();
        assertThat(PlainPath.resolve("a/../b.sh", here)).isNull();
    }

    @Test
    void anOptionOrNothingNamesNothing() {
        assertThat(PlainPath.resolve("-f", here)).isNull();
        assertThat(PlainPath.resolve("", here)).isNull();
    }

    @Test
    void aRegularFileIsFoundAndADirectoryIsNot() throws IOException {
        Files.writeString(here.resolve("run.sh"), "echo hi\n");
        Files.createDirectory(here.resolve("tools"));

        assertThat(PlainPath.regularFile("run.sh", here)).isEqualTo(here.resolve("run.sh").toAbsolutePath());
        assertThat(PlainPath.regularFile("tools", here)).isNull();
        assertThat(PlainPath.regularFile("missing.sh", here)).isNull();
    }
}
