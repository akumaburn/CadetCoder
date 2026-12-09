package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The order {@code ls} shows a directory's entries in, and which entries it shows. */
class ListingOrderTest {

    private static final ProjectTreeWalk TREE_WALK = new ProjectTreeWalk(new Configuration().getIndexing());

    @TempDir
    Path directory;

    private List<ListingEntry> entries;

    @BeforeEach
    void setUp() throws IOException {
        // Names, sizes and times that each put the three in a different order.
        Path big   = file("Banana.txt", 300, 100);
        Path small = file("apple.txt", 10, 300);
        Path dir   = Files.createDirectory(directory.resolve("cherry"));
        Files.setLastModifiedTime(dir, FileTime.from(Instant.ofEpochSecond(200)));
        entries = List.of(entry(big), entry(small), entry(dir));
    }

    private Path file(String name, int size, long modifiedSecond) throws IOException {
        Path file = Files.write(directory.resolve(name), new byte[size]);
        Files.setLastModifiedTime(file, FileTime.from(Instant.ofEpochSecond(modifiedSecond)));
        return file;
    }

    private static ListingEntry entry(Path path) throws IOException {
        return new ListingEntry(path, Files.readAttributes(path, BasicFileAttributes.class));
    }

    private List<String> namesIn(ListingOrder order) {
        return order.sorted(entries).stream().map(ListingEntry::name).toList();
    }

    @Test
    void byDefaultEntriesAreInNameOrderRegardlessOfCase() {
        assertThat(namesIn(new ListingOrder(false, false, false, false)))
                .containsExactly("apple.txt", "Banana.txt", "cherry");
    }

    @Test
    void timeWinsOverSizeWhenBothAreAsked() {
        assertThat(namesIn(new ListingOrder(true, true, false, false)))
                .containsExactly("Banana.txt", "cherry", "apple.txt");
    }

    @Test
    void sizeOrdersSmallestFirst() {
        List<String> names = namesIn(new ListingOrder(false, true, false, false));

        assertThat(names.indexOf("apple.txt")).isLessThan(names.indexOf("Banana.txt"));
    }

    @Test
    void directoriesFirstAndReversalApplyOnTopOfTheKey() {
        assertThat(namesIn(new ListingOrder(false, false, true, false)))
                .containsExactly("cherry", "apple.txt", "Banana.txt");
        assertThat(namesIn(new ListingOrder(false, false, true, true)))
                .containsExactly("Banana.txt", "apple.txt", "cherry");
    }

    @Test
    void sortingLeavesTheListItWasGivenAlone() {
        new ListingOrder(false, false, false, true).sorted(entries);

        assertThat(entries).extracting(ListingEntry::name).containsExactly("Banana.txt", "apple.txt", "cherry");
    }

    @Test
    void hiddenAndIgnoredEntriesAreLeftOutUnlessAllIsAsked() {
        ListingScope plain = new ListingScope(false,
                List.of(directory.getFileSystem().getPathMatcher("glob:*.log")), Integer.MAX_VALUE, TREE_WALK);
        ListingScope all = new ListingScope(true, List.of(), 1, TREE_WALK);

        assertThat(plain.includes(directory.resolve(".hidden"))).isFalse();
        assertThat(plain.includes(directory.resolve("build.log"))).isFalse();
        assertThat(plain.includes(directory.resolve("notes.txt"))).isTrue();
        assertThat(all.includes(directory.resolve(".hidden"))).isTrue();
        assertThat(all.reaches(1)).isTrue();
        assertThat(all.reaches(2)).isFalse();
    }
}
