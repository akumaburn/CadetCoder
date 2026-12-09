package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.test.TestOutputCapture;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/** Which lines of one file a search keeps. */
class GrepFileReaderTest {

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

    private static GrepFileReader aReader(String pattern, GrepMatching matching, BooleanSupplier stop) {
        return new GrepFileReader(Pattern.compile(pattern), matching, stop, TestServices.create().command(GrepCommand.class));
    }

    private static GrepMatching linesWithContext(int around) {
        return new GrepMatching(false, false, false, new GrepContext(around, around));
    }

    @Test
    void theMatchingLinesAreKeptWithTheirNumbersAndOffsets() throws IOException {
        Path file = Files.writeString(directory.resolve("a.txt"), "alpha\nbeta\ngamma beta\n");

        GrepFileReader.FileLines read = aReader("beta", linesWithContext(0), () -> false).read(file);

        assertThat(read.decodedLossily()).isFalse();
        assertThat(read.lines()).extracting(GrepMatch::lineNumber).containsExactly(2, 3);
        assertThat(read.lines().get(1).column()).isEqualTo(7);
    }

    @Test
    void theLinesAroundAMatchAreKeptAsContext() throws IOException {
        Path file = Files.writeString(directory.resolve("a.txt"), "one\ntwo\nthree\nfour\n");

        GrepFileReader.FileLines read = aReader("three", linesWithContext(1), () -> false).read(file);

        assertThat(read.lines()).extracting(GrepMatch::line).containsExactly("two", "three", "four");
        assertThat(read.lines()).extracting(GrepMatch::matched).containsExactly(false, true, false);
    }

    @Test
    void anInvertedSearchKeepsTheLinesThatDoNotMatch() throws IOException {
        Path file = Files.writeString(directory.resolve("a.txt"), "keep\ndrop\nkeep too\n");

        GrepFileReader.FileLines read =
                aReader("drop", new GrepMatching(true, false, false, null), () -> false).read(file);

        assertThat(read.lines()).extracting(GrepMatch::line).containsExactly("keep", "keep too");
    }

    @Test
    void aFileThatIsNotUtf8IsStillSearchedAndSaysSo() throws IOException {
        // 0xE9 is "é" in Latin-1 and not valid UTF-8 on its own.
        Path file = Files.write(directory.resolve("latin1.txt"),
                                new byte[] {'c', 'a', 'f', (byte) 0xE9, '\n', 'n', 'e', 'e', 'd', 'l', 'e', '\n'});

        GrepFileReader.FileLines read = aReader("needle", linesWithContext(0), () -> false).read(file);

        assertThat(read.decodedLossily()).isTrue();
        assertThat(read.lines()).extracting(GrepMatch::line).containsExactly("needle");
    }

    @Test
    void aBinaryFileContributesNothing() throws IOException {
        Path file = Files.write(directory.resolve("image.png"), new byte[] {(byte) 0x89, 'P', 'N', 'G', 0, 0});

        GrepFileReader.FileLines read = aReader("PNG", linesWithContext(0), () -> false).read(file);

        assertThat(read.lines()).isEmpty();
    }

    @Test
    void aStopAskedForPartWayLeavesTheFileUnfinishedAndSaysSo() throws IOException {
        String lines = IntStream.rangeClosed(1, 300).mapToObj(i -> "match " + i)
                                .collect(Collectors.joining("\n"));
        Path file = Files.writeString(directory.resolve("long.txt"), lines);

        GrepFileReader reader = aReader("match", linesWithContext(0), () -> true);
        GrepFileReader.FileLines read = reader.read(file);

        assertThat(reader.wasCutShort()).isTrue();
        assertThat(read.lines()).hasSizeLessThan(300);
        assertThat(output.getAllOutput()).contains("File search interrupted by user");
    }
}
