package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.IndexingConfig;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.io.File;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.OptionalLong;

/**
 * Tells the user how current the index behind a {@code search} is, when that is worth saying.
 *
 * <p>With automatic indexing on, the search itself brought the index up to date, so there is
 * nothing to say and a build time would only make the reader wonder whether it matters. With it
 * off, the results are as old as the last build, so the build time is shown, or the absence of
 * any index.</p>
 *
 * <p>Stateless.</p>
 */
final class IndexFreshness {

    private static final DateTimeFormatter INDEX_TIME_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private IndexFreshness() {
    }

    /**
     * Prints a note about the index's age, if one applies.
     *
     * @param indexing the indexing settings in force
     * @param clock    the zone the build time is written in
     */
    static void report(IndexingConfig indexing, Clock clock) {
        if (indexing.isEnabled()) {
            return;
        }
        File indexDir = new File(indexing.getIndexLocation());
        if (!indexDir.exists()) {
            OutputFormatter.printInfo("No index has been built, and automatic indexing is off; "
                    + "run '" + CommandUsage.prefix() + "index' to build one.");
            return;
        }
        OptionalLong lastBuilt = newestModified(indexDir);
        if (lastBuilt.isPresent()) {
            OutputFormatter.printInfo("Automatic indexing is off; these results are from the "
                    + "index built at " + INDEX_TIME_FORMAT.format(Instant.ofEpochMilli(lastBuilt.getAsLong()).atZone(clock.getZone())) + ".");
        }
    }

    /**
     * The most recent modification time across an index directory and the files directly in it.
     *
     * @param indexDir the index directory, or file
     * @return the newest time in milliseconds, or empty when none could be read
     */
    private static OptionalLong newestModified(File indexDir) {
        long   newest   = indexDir.lastModified();
        File[] children = indexDir.listFiles();
        if (children != null) {
            for (File child : children) {
                newest = Math.max(newest, child.lastModified());
            }
        }
        return newest > 0 ? OptionalLong.of(newest) : OptionalLong.empty();
    }
}
