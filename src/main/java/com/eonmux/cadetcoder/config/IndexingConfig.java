package com.eonmux.cadetcoder.config;

import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import com.eonmux.cadetcoder.util.WalkExclusions;

/**
 * The {@code indexing} section of {@code config.json}.
 *
 * <p>Not thread-safe; see {@link Configuration}.</p>
 */
public final class IndexingConfig implements WalkExclusions {

    /** Where the index lives when nobody has said otherwise, relative to the project. */
    private static final String DEFAULT_INDEX_LOCATION = ".cadet/index";

    private boolean  enabled                = true;
    private String   indexLocation          = DEFAULT_INDEX_LOCATION;
    /**
     * Directory names skipped while indexing.
     *
     * <p>The default is the shared project-walk list, so the index and the commands that walk
     * the tree agree on what is build output. Written out separately it knew about four names
     * and missed {@code dist}, {@code out}, {@code bin} and {@code obj}, so bundles and
     * compiled output were indexed and served back as project context while {@code grep} and
     * {@code ls} skipped the same directories. Hidden directories are not listed: discovery
     * skips them by the leading dot, as the walk does.</p>
     *
     * <p>Each entry is matched as a regular expression against a directory name, falling back
     * to a literal comparison when it is not valid regex.</p>
     */
    private String[] excludePatterns        = defaultExcludePatterns();

    private static String[] defaultExcludePatterns() {
        return ProjectTreeWalk.buildOutputDirectories()
                .stream().sorted().toArray(String[]::new);
    }
    private int      refreshIntervalMinutes = 60;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getIndexLocation() {
        return indexLocation;
    }

    /**
     * @param indexLocation where the index lives; a leading {@code ~} means the home directory,
     *                      and blank means the default location. Never null: {@code ContextEngine}
     *                      opens this path in its constructor, so a null here would fail every
     *                      command that needs context.
     */
    public void setIndexLocation(String indexLocation) {
        this.indexLocation = SettingCorrections.pathOrShipped(indexLocation, DEFAULT_INDEX_LOCATION);
    }

    @Override
    public String[] getExcludePatterns() {
        return excludePatterns.clone();
    }

    public void setExcludePatterns(String[] excludePatterns) {
        this.excludePatterns = SettingCorrections.sanitizedList(excludePatterns);
    }

    public int getRefreshIntervalMinutes() {
        return refreshIntervalMinutes;
    }

    /**
     * @param refreshIntervalMinutes how long an index stays fresh, or {@code 0} to index once
     *                               per run and then leave it alone
     */
    public void setRefreshIntervalMinutes(int refreshIntervalMinutes) {
        this.refreshIntervalMinutes = SettingCorrections.atLeast(refreshIntervalMinutes, 0);
    }
}
