package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.testing.TestClock;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.ui.AnsiStripper;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The walk, order and listing a glob is made of. */
class GlobPartsTest {

    @TempDir
    Path directory;

    private TestOutputCapture output;

    @BeforeEach
    void setUp() {
        output = new TestOutputCapture();
        output.startCapture();
    }

    @AfterEach
    void tearDown() {
        output.stopCapture();
    }

    private List<GlobMatch> walk(String glob, boolean includeDirs) throws IOException {
        GlobWalk.Query query = new GlobWalk.Query(
                directory, FileSystems.getDefault().getPathMatcher("glob:" + glob), includeDirs);
        TestServices services = TestServices.create();
        return GlobWalk.run(query, Integer.MAX_VALUE, services.command(GlobCommand.class),
                            services.services().treeWalk());
    }

    private static GlobMatch aMatch(String path, long size, long modifiedSecond) {
        return new GlobMatch(Path.of(path), FileTime.from(Instant.ofEpochSecond(modifiedSecond)), size, false);
    }

    @Test
    void aSingleStarStaysInTheStartDirectoryAndADoubleStarDoesNot() throws IOException {
        Files.writeString(directory.resolve("Top.java"), "x");
        Files.createDirectory(directory.resolve("pkg"));
        Files.writeString(directory.resolve("pkg/Deep.java"), "x");

        assertThat(walk("*.java", false)).extracting(GlobMatch::fileName).containsExactly("Top.java");
        assertThat(walk("**/*.java", false)).extracting(GlobMatch::fileName)
                                            .containsExactlyInAnyOrder("Top.java", "Deep.java");
    }

    @Test
    void hiddenDirectoriesBelowTheStartAreNotEntered() throws IOException {
        Files.createDirectory(directory.resolve(".cache"));
        Files.writeString(directory.resolve(".cache/Kept.java"), "x");

        assertThat(walk("**/*.java", false)).isEmpty();
    }

    @Test
    void directoriesAreMatchesOnlyWhenAskedFor() throws IOException {
        Files.createDirectory(directory.resolve("docs"));

        assertThat(walk("docs", false)).isEmpty();
        assertThat(walk("docs", true)).extracting(GlobMatch::isDirectory).containsExactly(true);
    }

    @Test
    void theOrderIsByTimeUnlessNameOrSizeIsAsked() {
        List<GlobMatch> matches = List.of(aMatch("b.txt", 1, 300), aMatch("a.txt", 3, 100), aMatch("c.txt", 2, 200));

        assertThat(matches.stream().sorted(new GlobOrder("time", false).comparator()))
                .extracting(GlobMatch::fileName).containsExactly("a.txt", "c.txt", "b.txt");
        assertThat(matches.stream().sorted(new GlobOrder("NAME", false).comparator()))
                .extracting(GlobMatch::fileName).containsExactly("a.txt", "b.txt", "c.txt");
        assertThat(matches.stream().sorted(new GlobOrder("size", true).comparator()))
                .extracting(GlobMatch::fileName).containsExactly("a.txt", "c.txt", "b.txt");
        assertThat(matches.stream().sorted(new GlobOrder("anything", false).comparator()))
                .extracting(GlobMatch::fileName).containsExactly("a.txt", "c.txt", "b.txt");
    }

    @Test
    void aPathWithNoFileNameHasAnEmptyOne() {
        assertThat(aMatch("/", 0, 0).fileName()).isEmpty();
    }

    @Test
    void aSizeAndAnAgeAreWrittenInWords() {
        assertThat(GlobListing.size(100)).isEqualTo("100 B");
        assertThat(GlobListing.size(2048)).isEqualTo(String.format("%.1f KB", 2.0));
        TestClock clock = TestClock.standing();
        Instant   now   = clock.instant();
        assertThat(GlobListing.age(FileTime.from(now), clock)).isEqualTo("just now");
        assertThat(GlobListing.age(FileTime.from(now.minus(Duration.ofHours(1).plusSeconds(5))), clock))
                .isEqualTo("1 hour ago");
        assertThat(GlobListing.age(FileTime.from(now.minus(Duration.ofDays(3).plusSeconds(5))), clock))
                .isEqualTo("3 days ago");
    }

    @Test
    void aPathTooLongForItsColumnKeepsItsEnd() {
        assertThat(GlobListing.fitPath("short", 10)).isEqualTo("short");
        assertThat(GlobListing.fitPath("a/very/long/path/Name.java", 10)).isEqualTo("…Name.java");
    }

    @Test
    void theCountIsOfWhatWasFoundAndTheLimitSaysWhatItLeftOut() {
        Path file = directory.resolve("a.txt");
        GlobMatch match = new GlobMatch(file, FileTime.from(Instant.now()), 5, false);

        new GlobListing(directory, false, TestClock.at(Instant.now())).show(List.of(match), 4, "*.txt", TestServices.create().command(GlobCommand.class));

        assertThat(AnsiStripper.strip(output.getAllOutput()))
                .contains("Files matching pattern: *.txt")
                .contains("a.txt  just now (5 B)")
                .contains("Found 5 matches")
                .contains("Showing the first 1; 4 more omitted by --limit.");
    }
}
