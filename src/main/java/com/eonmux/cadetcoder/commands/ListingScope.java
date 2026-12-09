package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.util.ProjectTreeWalk;

import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.util.List;

/**
 * Which entries a listing shows, and how far down a recursive one goes.
 *
 * @param showAll  whether hidden entries are shown ({@code -a})
 * @param ignored  the compiled {@code --ignore} globs, matched against each entry's name
 * @param maxDepth how many levels below the listed directory a recursive listing descends
 * @param treeWalk which directories a recursive listing does not descend into
 */
record ListingScope(boolean showAll, List<PathMatcher> ignored, int maxDepth,
                    ProjectTreeWalk treeWalk) {

    ListingScope {
        ignored = List.copyOf(ignored);
    }

    /**
     * Whether an entry read from a directory is shown.
     *
     * @param entry the entry's path
     * @return whether it is neither hidden (unless {@code -a}) nor matched by an ignore glob
     */
    boolean includes(Path entry) {
        Path name = entry.getFileName();
        if (!showAll && name.toString().startsWith(".")) {
            return false;
        }
        return ignored.stream().noneMatch(matcher -> matcher.matches(name));
    }

    /**
     * Whether a recursive listing descends into a directory it has shown.
     *
     * @param directory a directory entry
     * @return whether it is neither excluded by the project's rules nor hidden (unless {@code -a})
     */
    boolean descendsInto(ListingEntry directory) {
        String name = directory.name();
        return !treeWalk.isExcludedName(name) && (showAll || !name.startsWith("."));
    }

    /**
     * Whether a level of a recursive listing is still within reach.
     *
     * @param depth how far below the listed directory the level is
     * @return whether it is listed
     */
    boolean reaches(int depth) {
        return depth <= maxDepth;
    }
}
