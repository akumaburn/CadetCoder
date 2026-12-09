package com.eonmux.cadetcoder.config;

import com.eonmux.cadetcoder.util.UserPath;

/**
 * A value read from {@code config.json}, held as the nearest one its setting can mean anything at.
 *
 * <p>Applied rather than refused: a section setter that threw would be answered by
 * {@code ConfigStore} falling back to the shipped defaults for the whole file, which is one bad
 * value costing every other setting in it. See {@link Configuration}.</p>
 *
 * <p>Stateless, and safe to use from any thread.</p>
 */
final class SettingCorrections {

    private SettingCorrections() {
    }

    /**
     * A whole-number setting held at or above the smallest value it can mean anything at.
     *
     * @param value the value as it arrived
     * @param floor the smallest usable value
     * @return the value, or {@code floor} when it is below it
     */
    static int atLeast(int value, int floor) {
        return Math.max(floor, value);
    }

    /**
     * A setting held inside the range it can mean anything in.
     *
     * @param value the value as it arrived
     * @param low   the smallest usable value
     * @param high  the largest
     * @return the value, or the nearest end of the range when it falls outside
     */
    static int within(int value, int low, int high) {
        return Math.min(high, Math.max(low, value));
    }

    /** As {@link #within(int, int, int)}, for a setting written as a fraction. */
    static double within(double value, double low, double high) {
        return Math.min(high, Math.max(low, value));
    }

    /** As {@link #within(int, int, int)}, for a setting the provider takes as a float. */
    static float within(float value, float low, float high) {
        return Math.min(high, Math.max(low, value));
    }

    /**
     * A path setting as this class is prepared to hold it.
     *
     * <p>Absent, null and blank all mean the same thing -- that the user has not named a path --
     * and the answer to all three is the shipped location rather than a null that every reader
     * would have to check for.</p>
     *
     * @param path     the setting as it arrived, {@code null} included
     * @param shipped  where the file lives when nobody has said otherwise
     * @return the path to use, with a leading {@code ~} expanded; never {@code null}
     */
    static String pathOrShipped(String path, String shipped) {
        return path == null || path.isBlank()
               ? shipped : UserPath.expanded(path);
    }

    /**
     * Returns a list-valued setting as this class is prepared to hold it.
     *
     * <p>{@code config.json} is edited by hand, and Jackson passes on exactly what it finds: a JSON
     * {@code null} arrives here as a null array and a {@code null} inside a list as a null element.
     * No reader of these settings checks for either -- {@code SecurityValidator} asks
     * {@code getAllowedCommands().length} and lowercases every entry, and {@code glob}, {@code grep},
     * {@code ls} and the context indexer each wrap {@code getExcludePatterns()} in
     * {@code Arrays.asList} -- so one null in the file would be a NullPointerException on a path with
     * no recovery.</p>
     *
     * <p>Blank entries go the same way, because {@code cadet config} drops them on its own path and a
     * setting must not mean one thing typed at the prompt and another written to the file. An empty
     * exclude pattern is the reason it matters: compiled as a regular expression it matches every
     * directory name, so a single {@code ""} would exclude the whole project from indexing.</p>
     *
     * <p>The result is a copy, so the setting stays the configuration's rather than the caller's.</p>
     *
     * @param values the setting as it arrived, {@code null} included
     * @return the non-blank entries, trimmed; never {@code null}
     */
    static String[] sanitizedList(String[] values) {
        if (values == null) {
            return new String[0];
        }
        return java.util.Arrays.stream(values)
                .filter(java.util.Objects::nonNull)
                .map(String::trim)
                .filter(entry -> !entry.isEmpty())
                .toArray(String[]::new);
    }
}
