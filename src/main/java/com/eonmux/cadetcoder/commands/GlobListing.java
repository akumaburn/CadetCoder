package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.UnifiedOutput;

import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Prints glob results as aligned rows of path, age and size, then how many there were.
 *
 * @param startPath where the search started, which relative paths are shown against
 * @param fullPaths whether absolute paths are shown instead ({@code -f})
 * @param clock     the time each age is counted to, and the zone a date is written in
 */
record GlobListing(Path startPath, boolean fullPaths, Clock clock) {

    /** Prefix marking a directory in the listing. */
    private static final String DIRECTORY_TAG = "[DIR] ";

    /** Widest the path column is allowed to grow, so one deep path does not indent every row. */
    private static final int MAX_PATH_COLUMN = 72;

    private static final long MINUTE_MILLIS = 60_000L;
    private static final long HOUR_MILLIS   = 3_600_000L;
    private static final long DAY_MILLIS    = 86_400_000L;
    private static final long MONTH_MILLIS  = 2_592_000_000L;

    /** The size units after bytes, one letter each. */
    private static final String UNITS = "KMGTPE";

    /**
     * Prints the rows, then the count.
     *
     * <p>The count is of what the search found, not of what is shown: a tree of 5,000 Java files
     * searched with {@code -l 20} found 5,000, and saying "Found 20 matches" would be neither true
     * nor a number anyone could act on. What {@code --limit} left out is said separately.</p>
     *
     * @param shown          the matches to print, in order
     * @param omittedByLimit how many more the search found that {@code --limit} left out
     * @param pattern        the glob, for the header
     * @param log            where the totals are recorded
     */
    void show(List<GlobMatch> shown, int omittedByLimit, String pattern, LoggingCommandSupport log) {
        log.logStep("Displaying results", String.format("Show full path: %b, Total matches: %d", fullPaths, shown.size()));
        OutputFormatter.printHeader("Files matching pattern: " + pattern);

        int pathWidth = pathColumn(shown);
        int timeWidth = shown.stream().mapToInt(match -> age(match.modifiedTime(), clock).length()).max().orElse(0);
        for (GlobMatch match : shown) {
            // Stripped: a directory has no size, so the padding under the size column would other-
            // wise run off the end of its row as whitespace nobody can see and every copy carries.
            UnifiedOutput.println(String.format("%-" + pathWidth + "s  %-" + timeWidth + "s%s",
                    fitPath(name(match), pathWidth), age(match.modifiedTime(), clock), sizeColumn(match)).stripTrailing());
        }

        UnifiedOutput.println();
        int found = shown.size() + omittedByLimit;
        OutputFormatter.printSuccess(String.format("Found %d match%s", found, found == 1 ? "" : "es"));
        if (omittedByLimit > 0) {
            OutputFormatter.printInfo(String.format(
                    "Showing the first %d; %d more omitted by --limit. Raise or drop it to see them.",
                    shown.size(), omittedByLimit));
        }
        recordTotals(shown, log);
    }

    /**
     * The width of the path column: as wide as the widest path shown, up to a limit.
     *
     * <p>Measured rather than fixed, so a long path does not push its own timestamp out of line
     * and a listing of short names does not waste half the terminal; capped, so one very long path
     * does not set the column for everything else.</p>
     */
    private int pathColumn(List<GlobMatch> shown) {
        int widest = shown.stream().mapToInt(match -> name(match).length()).max().orElse(0);
        return Math.min(widest, MAX_PATH_COLUMN);
    }

    /** The path as the row shows it, tagged when it is a directory. */
    private String name(GlobMatch match) {
        Path displayPath = fullPaths ? match.path().toAbsolutePath() : startPath.relativize(match.path());
        return (match.isDirectory() ? DIRECTORY_TAG : "") + displayPath;
    }

    private static String sizeColumn(GlobMatch match) {
        return match.isDirectory() ? "" : String.format(" (%s)", size(match.size()));
    }

    private static void recordTotals(List<GlobMatch> shown, LoggingCommandSupport log) {
        int  dirCount  = (int) shown.stream().filter(GlobMatch::isDirectory).count();
        long totalSize = shown.stream().filter(match -> !match.isDirectory()).mapToLong(GlobMatch::size).sum();
        log.logDataProcessing("display", "files displayed", shown.size() - dirCount, 0);
        log.logDataProcessing("display", "directories displayed", dirCount, 0);
        if (totalSize > 0) {
            log.logDataProcessing("display", "total file size bytes", (int) totalSize, 0);
        }
    }

    /**
     * A path cut to the column it has to sit in, keeping the end of it.
     *
     * <p>A path printed whole when it is longer than the column would push its own timestamp past
     * everyone else's and break the alignment the column exists to provide. The end is what is
     * kept, because a path identifies a file by its last segments and the rows sharing a directory
     * all begin alike.</p>
     *
     * @param path  the path as it would be shown
     * @param width the column it has
     * @return the path, or its tail behind an ellipsis
     */
    static String fitPath(String path, int width) {
        if (path.length() <= width || width < 2) {
            return path;
        }
        return "…" + path.substring(path.length() - (width - 1));
    }

    /**
     * A size in the largest unit that keeps it at one or more.
     *
     * @param bytes the size in bytes
     * @return for example {@code 512 B} or {@code 1.5 KB}
     */
    static String size(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        int    exp = (int) (Math.log(bytes) / Math.log(1024));
        String pre = UNITS.charAt(Math.min(exp - 1, UNITS.length() - 1)) + "";
        return String.format("%.1f %sB", bytes / Math.pow(1024, exp), pre);
    }

    /**
     * How long ago a file was modified, in words; a date once it is a month old.
     *
     * @param fileTime when the file was last modified
     * @param clock    the time the age is counted to, and the zone a date is written in
     * @return the age
     */
    static String age(FileTime fileTime, Clock clock) {
        long millis = clock.millis() - fileTime.toMillis();
        if (millis < MINUTE_MILLIS) {
            return "just now";
        }
        if (millis < HOUR_MILLIS) {
            return plural(millis / MINUTE_MILLIS, "min", "mins") + " ago";
        }
        if (millis < DAY_MILLIS) {
            return plural(millis / HOUR_MILLIS, "hour", "hours") + " ago";
        }
        if (millis < MONTH_MILLIS) {
            return plural(millis / DAY_MILLIS, "day", "days") + " ago";
        }
        LocalDateTime dateTime = LocalDateTime.ofInstant(fileTime.toInstant(), clock.getZone());
        return dateTime.format(DateTimeFormatter.ofPattern("MMM dd HH:mm"));
    }

    /** Renders a count with the singular or plural form of its unit. */
    private static String plural(long count, String singular, String plural) {
        return count + " " + (count == 1 ? singular : plural);
    }
}
