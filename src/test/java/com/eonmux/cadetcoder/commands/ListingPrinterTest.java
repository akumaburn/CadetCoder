package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestClock;
import com.eonmux.cadetcoder.ui.AnsiStripper;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** How {@code ls} writes a directory's entries and what they add up to. */
class ListingPrinterTest {

    /** The time each entry's age is counted to: when the test started. */
    private final TestClock clock = TestClock.at(Instant.now());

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

    private static ListingEntry entry(Path path) throws IOException {
        return new ListingEntry(path, Files.readAttributes(path, BasicFileAttributes.class));
    }

    private ListingPrinter aPrinter(ListingFormat format) {
        return new ListingPrinter(new ListingOrder(false, false, false, false), format, clock);
    }

    @Test
    void theShortFormMarksADirectoryWithASlash() throws IOException {
        Path dir  = Files.createDirectory(directory.resolve("src"));
        Path file = Files.writeString(directory.resolve("notes.txt"), "x");

        assertThat(ListingFormat.SHORT.plain(entry(dir), clock)).isEqualTo("src/");
        assertThat(ListingFormat.SHORT.plain(entry(file), clock)).isEqualTo("notes.txt");
    }

    @Test
    void theLongFormPutsTypePermissionsSizeAndAgeBeforeTheName() throws IOException {
        Path file = Files.writeString(directory.resolve("notes.txt"), "abc");
        Path dir  = Files.createDirectory(directory.resolve("src"));

        assertThat(ListingFormat.LONG.plain(entry(file), clock)).startsWith("-").contains("       3B ").endsWith(" notes.txt");
        assertThat(ListingFormat.LONG.plain(entry(dir), clock)).startsWith("d").contains("        - ").endsWith(" src");
    }

    @Test
    void aDirectoryIsListedThenSummed() throws IOException {
        Files.writeString(directory.resolve("a.txt"), "abc");
        Files.createDirectory(directory.resolve("sub"));
        List<ListingEntry> entries = List.of(entry(directory.resolve("a.txt")), entry(directory.resolve("sub")));

        aPrinter(ListingFormat.SHORT).show(directory, entries);

        assertThat(AnsiStripper.strip(output.getAllOutput()))
                .contains("a.txt")
                .contains("sub/")
                .contains("1 file, 1 directory, total size: 3B");
    }

    @Test
    void anEmptyDirectorySaysSo() {
        aPrinter(ListingFormat.LONG).show(directory, List.of());

        assertThat(AnsiStripper.strip(output.getAllOutput())).contains("Empty directory");
    }

    @Test
    void entriesComeBackInTheListingsOrder() throws IOException {
        Files.writeString(directory.resolve("b.txt"), "x");
        Files.writeString(directory.resolve("a.txt"), "x");
        List<ListingEntry> entries = List.of(entry(directory.resolve("b.txt")), entry(directory.resolve("a.txt")));

        assertThat(aPrinter(ListingFormat.SHORT).inOrder(entries))
                .extracting(ListingEntry::name).containsExactly("a.txt", "b.txt");
    }
}
