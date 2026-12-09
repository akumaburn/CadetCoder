package com.eonmux.cadetcoder.util;

/**
 * The directory names a walk of the project leaves out, as the settings name them.
 *
 * <p>Declared here, beside {@link ProjectTreeWalk}, because the walk is what needs it; the indexing
 * settings implement it. Asked again at every walk, so a change made while the run goes on applies
 * to the next one.</p>
 *
 * <p>Implementations are read from every thread that walks the project, so they answer with a copy
 * the caller may keep.</p>
 */
@FunctionalInterface
public interface WalkExclusions {

    /**
     * @return the patterns, each matched as a regular expression against a directory name and
     *         compared literally when it is not one; never {@code null}
     */
    String[] getExcludePatterns();
}
