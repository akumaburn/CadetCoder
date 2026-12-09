package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.ThemedOutputFormatter;
import com.eonmux.cadetcoder.ui.UnifiedOutput;

import java.nio.file.Files;
import java.time.Clock;
import java.util.Set;

/**
 * How one entry of a listing is written: its name alone, or with the columns of a long listing.
 *
 * <p>Each entry is written twice over: once to the console, coloured, and once as plain text for
 * the copy of the listing kept in the debug log.</p>
 */
enum ListingFormat {

    /** The name, marked {@code /} for a directory and {@code *} for an executable. */
    SHORT {
        @Override
        String plain(ListingEntry entry, Clock clock) {
            String name = entry.name();
            if (entry.isDirectory()) {
                return name + "/";
            }
            return Files.isExecutable(entry.path()) ? name + "*" : name;
        }

        @Override
        void print(ListingEntry entry, Clock clock) {
            printName(entry);
        }
    },

    /** Type, permissions, size and age, then the name. */
    LONG {
        @Override
        String plain(ListingEntry entry, Clock clock) {
            return columns(entry, clock) + entry.name();
        }

        @Override
        void print(ListingEntry entry, Clock clock) {
            // The columns carry no colour, so they are printed as they are and only the name is
            // coloured after them.
            UnifiedOutput.print(columns(entry, clock));
            printName(entry);
        }
    };

    /** File extensions rendered in the source-code accent colour. */
    private static final Set<String> SOURCE_SUFFIXES = Set.of(".java", ".py", ".js", ".ts", ".cpp", ".c");

    /**
     * The entry as plain text, for the debug log.
     *
     * @param entry the entry
     * @param clock the time its age is counted to, and the zone a date is written in
     * @return its line, without colour
     */
    abstract String plain(ListingEntry entry, Clock clock);

    /**
     * Prints the entry to the console, its name coloured by what it is.
     *
     * @param entry the entry
     * @param clock the time its age is counted to, and the zone a date is written in
     */
    abstract void print(ListingEntry entry, Clock clock);

    /** The columns of a long listing that come before the name, with the space after them. */
    private static String columns(ListingEntry entry, Clock clock) {
        String type        = entry.isDirectory() ? "d" : "-";
        String permissions = ListingColumns.permissions(entry.path());
        String size        = entry.isDirectory() ? "-" : ListingColumns.size(entry.attrs().size());
        String modified    = ListingColumns.age(entry.attrs().lastModifiedTime(), clock);
        return String.format("%s%s %8s %s ", type, permissions, size, modified);
    }

    /**
     * Prints the name in the colour for what it is.
     *
     * <p>Colour, not status. printInfo/printSuccess prepend the console's information and success
     * markers, so a directory printed as "ℹ src/" and an executable as "✓ build*" -- and in the
     * long format the marker landed in the middle of the row, after the permissions and date.
     * printPath/printAccent2/printAccent1 colour the text and add nothing to it.</p>
     */
    private static void printName(ListingEntry entry) {
        String name = entry.name();
        if (entry.isDirectory()) {
            ThemedOutputFormatter.printPath(name + "/");
        } else if (Files.isExecutable(entry.path())) {
            ThemedOutputFormatter.printAccent2(name + "*");
        } else if (isSourceName(name)) {
            ThemedOutputFormatter.printAccent1(name);
        } else {
            UnifiedOutput.println(name);
        }
    }

    /** Whether {@code name} names a source file, by extension. */
    private static boolean isSourceName(String name) {
        return SOURCE_SUFFIXES.stream().anyMatch(name::endsWith);
    }
}
