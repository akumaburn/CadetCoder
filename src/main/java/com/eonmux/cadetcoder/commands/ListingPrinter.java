package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.UnifiedOutput;

import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Locale;

/**
 * Prints one directory's entries in the order and format a listing asked for, with a summary line,
 * and copies the listing to the debug log.
 */
final class ListingPrinter {

    /** Where the copy of each listing is filed in the debug log. */
    private static final String DEBUG_SECTION = "Directory Listing";

    private final ListingOrder  order;
    private final ListingFormat format;
    private final Clock         clock;

    /**
     * What one directory's entries add up to.
     *
     * @param files       how many are not directories
     * @param directories how many are
     * @param bytes       the size of the files together
     */
    private record Totals(int files, int directories, long bytes) {

        static Totals of(List<ListingEntry> entries) {
            int  directories = (int) entries.stream().filter(ListingEntry::isDirectory).count();
            long bytes       = entries.stream().filter(entry -> !entry.isDirectory())
                                      .mapToLong(entry -> entry.attrs().size()).sum();
            return new Totals(entries.size() - directories, directories, bytes);
        }
    }

    /**
     * @param order  the order entries are shown in
     * @param format how each entry is written
     * @param clock  the time each entry's age is counted to, and the zone a date is written in
     */
    ListingPrinter(ListingOrder order, ListingFormat format, Clock clock) {
        this.order  = order;
        this.format = format;
        this.clock  = clock;
    }

    /**
     * The entries in the order they are shown in.
     *
     * @param entries the entries, as read
     * @return a new list in the listing's order
     */
    List<ListingEntry> inOrder(List<ListingEntry> entries) {
        return order.sorted(entries);
    }

    /**
     * Prints one directory's entries, then how many files and directories they are and their size.
     *
     * @param dir     the directory, for the debug log
     * @param entries its entries, in the order to show them
     */
    void show(Path dir, List<ListingEntry> entries) {
        if (entries.isEmpty()) {
            DebugLogger debugLogger = DebugLogger.getInstance();
            debugLogger.debug(DEBUG_SECTION, String.format("DIRECTORY: %s", dir.toString()));
            debugLogger.debug(DEBUG_SECTION, "ENTRIES: 0");
            debugLogger.debug(DEBUG_SECTION, "CONTENT: <empty directory>");
            OutputFormatter.printInfo("Empty directory");
            return;
        }

        StringBuilder listing = new StringBuilder();
        for (ListingEntry entry : entries) {
            listing.append(format.plain(entry, clock)).append("\n");
            format.print(entry, clock);
        }

        Totals totals = Totals.of(entries);
        UnifiedOutput.println();
        String summary = String.format(
                "%d file%s, %d director%s, total size: %s",
                totals.files(), totals.files() == 1 ? "" : "s",
                totals.directories(), totals.directories() == 1 ? "y" : "ies",
                ListingColumns.size(totals.bytes()));
        OutputFormatter.printInfo(summary);
        listing.append("\nSUMMARY: ").append(summary);
        record(dir, entries.size(), totals, listing);
    }

    /** The whole of what was shown, for the debug log. */
    private void record(Path dir, int entryCount, Totals totals, StringBuilder listing) {
        DebugLogger debugLogger = DebugLogger.getInstance();
        debugLogger.debug(DEBUG_SECTION, String.format("DIRECTORY: %s", dir.toString()));
        debugLogger.debug(DEBUG_SECTION, String.format("TOTAL_ENTRIES: %d", entryCount));
        debugLogger.debug(DEBUG_SECTION, String.format("FILES: %d", totals.files()));
        debugLogger.debug(DEBUG_SECTION, String.format("DIRECTORIES: %d", totals.directories()));
        debugLogger.debug(DEBUG_SECTION, String.format("TOTAL_SIZE: %d bytes", totals.bytes()));
        debugLogger.debug(DEBUG_SECTION, String.format("FORMAT: %s", format.name().toLowerCase(Locale.ROOT)));
        debugLogger.debug(DEBUG_SECTION, String.format("LISTING_LENGTH: %d characters", listing.length()));
        debugLogger.debug(DEBUG_SECTION, "=== DIRECTORY LISTING START ===");
        debugLogger.debug(DEBUG_SECTION, listing.toString());
        debugLogger.debug(DEBUG_SECTION, "=== DIRECTORY LISTING END ===");
    }
}
