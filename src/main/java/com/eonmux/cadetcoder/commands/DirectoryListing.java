package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.UnifiedOutput;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;

/**
 * Reads directories and prints their entries, one directory or a whole tree of them.
 *
 * <p>The tallies of a recursive listing are kept on the instance rather than in the recursive
 * method, so every level counts into the same figures and the totals describe the whole walk.</p>
 *
 * <p>Not thread-safe: one instance serves one listing on one thread.</p>
 */
final class DirectoryListing {

    /** How many entries a recursive walk looks at between one interrupt check and the next. */
    private static final int ENTRIES_BETWEEN_INTERRUPT_CHECKS = 10;

    /** How many entries one directory read takes between one interrupt check and the next. */
    private static final int ENTRIES_BETWEEN_READ_CHECKS = 50;

    /** What an interrupted listing says, wherever it notices. */
    private static final String STOPPED = "Operation interrupted";

    private final ListingScope          scope;
    private final ListingPrinter        printer;
    private final BooleanSupplier       interrupted;
    private final LoggingCommandSupport log;

    private int walked;
    private int descended;
    private int skipped;

    /**
     * @param scope       which entries are shown, and how deep a recursive listing goes
     * @param printer     how the entries of each directory are shown
     * @param interrupted whether the person at the terminal has asked for this to stop
     * @param log         where the listing narrates itself
     */
    DirectoryListing(ListingScope scope, ListingPrinter printer, BooleanSupplier interrupted,
                     LoggingCommandSupport log) {
        this.scope       = scope;
        this.printer     = printer;
        this.interrupted = interrupted;
        this.log         = log;
    }

    /** @return how many entries a recursive listing has looked at, across every level */
    int walked() {
        return walked;
    }

    /** @return how many directories a recursive listing has descended into */
    int descended() {
        return descended;
    }

    /** @return how many directories a recursive listing has left alone */
    int skipped() {
        return skipped;
    }

    /**
     * Prints one directory's entries.
     *
     * @param dir the directory
     * @throws IOException if it cannot be read, or the person asked for the listing to stop
     */
    void list(Path dir) throws IOException {
        List<ListingEntry> entries = entriesOf(dir);
        log.logDataProcessing("directory_listing", "entries found", entries.size(), 0);
        printer.show(dir, printer.inOrder(entries));
    }

    /**
     * Prints a directory's entries, then those of each directory below it, as deep as the scope
     * reaches.
     *
     * @param root the directory the listing starts at
     * @throws IOException if a directory cannot be read, or the person asked for the listing to stop
     */
    void listRecursively(Path root) throws IOException {
        listLevel(root, 0);
        log.logDataProcessing("recursive_listing", "entries walked", walked, 0);
        log.logDataProcessing("recursive_listing", "directories descended into", descended, 0);
        log.logDataProcessing("recursive_listing", "directories skipped", skipped, 0);
    }

    private void listLevel(Path dir, int depth) throws IOException {
        if (interrupted.getAsBoolean()) {
            log.logStep("Recursive listing", "Interrupted by user at depth " + depth);
            OutputFormatter.printWarning("Operation interrupted by user");
            throw new IOException(STOPPED);
        }
        if (!scope.reaches(depth)) {
            return;
        }
        if (depth > 0) {
            OutputFormatter.printHeader(dir.toString());
        }

        // Read ONCE, and the same entries both shown and descended into.
        List<ListingEntry> entries = entriesOf(dir);
        log.logDataProcessing("directory_listing", "entries found", entries.size(), 0);
        List<ListingEntry> shown = printer.inOrder(entries);
        printer.show(dir, shown);
        for (ListingEntry entry : shown) {
            walkPast(entry, depth);
        }
    }

    /** Counts one entry of a recursive listing, and descends into it when it is a directory. */
    private void walkPast(ListingEntry entry, int depth) throws IOException {
        // Asked every ten ENTRIES rather than every ten directories, so a deep tree of small
        // directories is asked as often as one large directory is.
        walked++;
        if (walked % ENTRIES_BETWEEN_INTERRUPT_CHECKS == 0 && interrupted.getAsBoolean()) {
            log.logStep("Recursive listing", "Interrupted by user after " + walked
                                             + " entries at depth " + depth);
            OutputFormatter.printWarning("Operation interrupted by user");
            throw new IOException(STOPPED);
        }
        if (!entry.isDirectory()) {
            return;
        }
        if (scope.descendsInto(entry)) {
            descended++;
            UnifiedOutput.println();
            listLevel(entry.path(), depth + 1);
        } else {
            skipped++;
        }
    }

    /**
     * Reads one directory's entries, leaving out what the scope does not show.
     *
     * <p>An entry whose attributes cannot be read is left out too, and the person is told how many
     * were, so they are not silently omitted.</p>
     *
     * @param dir the directory
     * @return its entries, in the order the file system gave them
     * @throws IOException if it cannot be read, or the person asked for the listing to stop
     */
    List<ListingEntry> entriesOf(Path dir) throws IOException {
        log.logStep("Listing directory contents", dir.toString());
        List<ListingEntry> entries    = new ArrayList<>();
        int                processed  = 0;
        int                unreadable = 0;

        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
            for (Path entry : stream) {
                processed++;
                if (processed % ENTRIES_BETWEEN_READ_CHECKS == 0 && interrupted.getAsBoolean()) {
                    throw readingStopped(processed);
                }
                if (scope.includes(entry)) {
                    Optional<ListingEntry> read = read(entry);
                    read.ifPresent(entries::add);
                    unreadable += read.isPresent() ? 0 : 1;
                }
            }
        }
        if (unreadable > 0) {
            OutputFormatter.printWarning(unreadable + " entr" + (unreadable == 1 ? "y" : "ies")
                    + " could not be read and were skipped (check file permissions)");
        }
        return entries;
    }

    /**
     * What a directory read that the person stopped ends with.
     *
     * <p>The thread's interrupt status is set, so callers higher up the stack can still observe that
     * the work was taken back after it has been turned into an I/O failure.</p>
     */
    private IOException readingStopped(int processed) {
        log.logStep("Directory listing", "Interrupted by user after processing " + processed + " entries");
        OutputFormatter.printWarning("Operation interrupted by user");
        Thread.currentThread().interrupt();
        return new IOException(STOPPED, new InterruptedException("User interrupted the operation"));
    }

    /** One entry with its attributes, or nothing when they cannot be read. */
    private Optional<ListingEntry> read(Path entry) {
        try {
            return Optional.of(new ListingEntry(entry, Files.readAttributes(entry, BasicFileAttributes.class)));
        } catch (IOException e) {
            log.logWarning("File attributes", "Could not read attributes for " + entry + ": " + e.getMessage());
            return Optional.empty();
        }
    }
}
