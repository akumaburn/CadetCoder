package com.eonmux.cadetcoder.commands;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * The text of the columns of a long listing: permissions, size and age.
 */
final class ListingColumns {

    /** Width of the modification-time column, so the size and name columns stay aligned. */
    private static final int TIME_COLUMN_WIDTH = 12;

    private static final long MINUTE_MILLIS = 60_000L;
    private static final long HOUR_MILLIS   = 3_600_000L;
    private static final long DAY_MILLIS    = 86_400_000L;
    private static final long WEEK_MILLIS   = 604_800_000L;

    /** The size units after bytes, one letter each. */
    private static final String UNITS = "KMGTPE";

    private ListingColumns() {
    }

    /**
     * The permissions column, as this process may use the entry.
     *
     * @param path the entry
     * @return nine characters, {@code rwx} for each of the three classes, a dash where denied
     */
    static String permissions(Path path) {
        StringBuilder perms = new StringBuilder("rwxrwxrwx");
        if (!Files.isReadable(path)) {
            denied(perms, 0);
        }
        if (!Files.isWritable(path)) {
            denied(perms, 1);
        }
        if (!Files.isExecutable(path)) {
            denied(perms, 2);
        }
        return perms.toString();
    }

    /** Puts a dash in one permission's place for all three classes. */
    private static void denied(StringBuilder perms, int offset) {
        perms.setCharAt(offset, '-');
        perms.setCharAt(offset + 3, '-');
        perms.setCharAt(offset + 6, '-');
    }

    /**
     * A size in the largest unit that keeps it at one or more.
     *
     * @param bytes the size in bytes
     * @return for example {@code 512B} or {@code 1.5K}
     */
    static String size(long bytes) {
        if (bytes < 1024) {
            return bytes + "B";
        }
        int exp = (int) (Math.log(bytes) / Math.log(1024));
        // Clamped so exabyte-scale sizes do not run off the end of the unit letters.
        String pre = UNITS.charAt(Math.min(exp - 1, UNITS.length() - 1)) + "";
        return String.format("%.1f%s", bytes / Math.pow(1024, exp), pre);
    }

    /**
     * How long ago a file was modified, right-aligned in its column; a date once it is a week old.
     *
     * @param fileTime when the file was last modified
     * @param clock    the time the age is counted to, and the zone a date is written in
     * @return the age column
     */
    static String age(FileTime fileTime, Clock clock) {
        long millis = clock.millis() - fileTime.toMillis();
        if (millis >= WEEK_MILLIS) {
            LocalDateTime dateTime = LocalDateTime.ofInstant(fileTime.toInstant(), clock.getZone());
            return dateTime.format(DateTimeFormatter.ofPattern("MMM dd HH:mm"));
        }
        // Pluralised, and padded once at the end rather than by each branch spelling out its own
        // trailing spaces -- so no branch, "just now" included, ends up narrower than the rest.
        return padTime(recentAge(millis));
    }

    /** An age under a week, in words. */
    private static String recentAge(long millis) {
        if (millis < 0) {
            // Modification time is in the future (clock skew, time zone, or misconfiguration).
            return "future date";
        }
        if (millis < MINUTE_MILLIS) {
            return "just now";
        }
        if (millis < HOUR_MILLIS) {
            return ago(millis / MINUTE_MILLIS, "min", "mins");
        }
        if (millis < DAY_MILLIS) {
            return ago(millis / HOUR_MILLIS, "hr", "hrs");
        }
        return ago(millis / DAY_MILLIS, "day", "days");
    }

    /** e.g. {@code "1 day ago"}, {@code "3 days ago"}. */
    private static String ago(long count, String singular, String plural) {
        return count + " " + (count == 1 ? singular : plural) + " ago";
    }

    /** Right-aligns a relative time in the fixed column. */
    private static String padTime(String text) {
        return text.length() >= TIME_COLUMN_WIDTH
               ? text
               : " ".repeat(TIME_COLUMN_WIDTH - text.length()) + text;
    }
}
