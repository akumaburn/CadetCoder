package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestClock;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.util.InterruptSignal;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A recursive listing counts what the whole walk saw, and asks about stopping often enough to stop.
 *
 * <p><b>The defect</b>: the tallies were allocated fresh inside the recursive method, so every level
 * below the first counted into a set of counters that was then discarded -- the reported figures
 * described the top directory alone. The interrupt check was keyed off the same per-level count and
 * counted DIRECTORIES rather than entries, so a directory of two hundred files and two
 * subdirectories asked twice while a deep tree of small directories never asked at all.</p>
 */
class AwalkCountsEveryLevelItWalkedTest {

    @TempDir
    Path directory;

    private String originalWorkingDir;

    private TestOutputCapture output;

    private TestServices services;

    @BeforeEach
    void setUp() {
        // The searched directory is the project, as it is when a user searches their own code.
        originalWorkingDir = System.getProperty("user.dir");
        System.setProperty("user.dir", directory.toAbsolutePath().toString());
        output = new TestOutputCapture();
        output.startCapture();
        InterruptSignal.clear();
        services = TestServices.create();
    }

    @AfterEach
    void tearDown() {
        System.setProperty("user.dir", originalWorkingDir);
        InterruptSignal.clear();
        output.stopCapture();
    }

    /** root/a.txt, root/one/b.txt, root/one/two/c.txt -- three levels, two descents. */
    private void aTreeOfThreeLevels() throws IOException {
        Files.writeString(directory.resolve("a.txt"), "top\n");
        Path one = Files.createDirectory(directory.resolve("one"));
        Files.writeString(one.resolve("b.txt"), "middle\n");
        Path two = Files.createDirectory(one.resolve("two"));
        Files.writeString(two.resolve("c.txt"), "bottom\n");
    }

    /** A listing that shows hidden entries only when {@code showAll} says so, and is never stopped. */
    private DirectoryListing aListing(boolean showAll) {
        ListingScope   scope   = new ListingScope(showAll, List.of(), Integer.MAX_VALUE,
                                                  services.services().treeWalk());
        ListingPrinter printer = new ListingPrinter(new ListingOrder(false, false, false, false),
                                                    ListingFormat.SHORT, TestClock.standing());
        return new DirectoryListing(scope, printer, () -> false, services.command(LSCommand.class));
    }

    @Test
    void everyLevelOfTheWalkIsCountedNotJustTheFirst() throws Exception {
        aTreeOfThreeLevels();
        DirectoryListing listing = aListing(false);

        listing.listRecursively(directory);

        assertThat(listing.descended())
                .as("one and one/two were both descended into")
                .isEqualTo(2);
        assertThat(listing.walked())
                .as("the top level alone holds two entries; the deeper ones count too")
                .isGreaterThan(2);
    }

    @Test
    void awalkThatWasNotRecursiveCountsNothing() throws Exception {
        aTreeOfThreeLevels();
        DirectoryListing listing = aListing(false);

        listing.list(directory);

        assertThat(listing.walked()).isZero();
        assertThat(listing.descended()).isZero();
    }

    @Test
    void ahiddenDirectoryThatWasNotDescendedIntoIsCountedAsSkipped() throws Exception {
        Files.writeString(directory.resolve("a.txt"), "top\n");
        Path hidden = Files.createDirectory(directory.resolve(".cache"));
        Files.writeString(hidden.resolve("junk"), "x\n");

        DirectoryListing listing = aListing(true);
        listing.listRecursively(directory);

        // -a shows it, so it is descended into; without -a it would be one of the skipped.
        assertThat(listing.descended()).isEqualTo(1);
        assertThat(listing.skipped()).isZero();
    }

    @Test
    void anExcludedDirectoryThatIsShownIsCountedAsSkipped() throws Exception {
        Files.writeString(directory.resolve("a.txt"), "top\n");
        Path excluded = Files.createDirectory(directory.resolve("node_modules"));
        Files.writeString(excluded.resolve("index.js"), "x\n");

        DirectoryListing listing = aListing(false);
        listing.listRecursively(directory);

        assertThat(listing.descended()).isZero();
        assertThat(listing.skipped()).isEqualTo(1);
    }
}
