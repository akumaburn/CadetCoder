package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.util.ProjectTreeWalk;

import java.io.IOException;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;

/**
 * One walk of the tree below a glob's start directory, collecting the paths the glob matches.
 *
 * <p>Hidden and excluded directories below the start are pruned; the start directory itself never
 * is, even when it is hidden.</p>
 */
final class GlobWalk extends SimpleFileVisitor<Path> {

    /**
     * What a walk looks for.
     *
     * @param start       the directory the walk starts at
     * @param matcher     the compiled glob
     * @param includeDirs whether directories can be matches as well as files ({@code -d})
     */
    record Query(Path start, PathMatcher matcher, boolean includeDirs) {

        /**
         * Decides whether a discovered path matches the user's glob, using the documented semantics:
         *
         * <ul>
         *   <li>{@code *} matches within a single path component (it does not cross directory
         *       separators), so {@code *.java} matches only top-level {@code .java} files relative to
         *       the start directory.</li>
         *   <li>{@code **} crosses directory boundaries, so {@code **}{@code /*.java} matches
         *       {@code .java} files at any depth, including in the start directory itself.</li>
         * </ul>
         *
         * The pattern is tested against the path relative to the start directory (the primary,
         * documented form) and, as a convenience, against the absolute path. This lets a leading
         * {@code **} match start-directory entries (whose relative form has no directory prefix)
         * while NOT broadening a single {@code *} pattern into an implicit recursive match.
         * Per-component subpath matching is intentionally omitted because it widened {@code *}
         * patterns to behave like {@code **}, contradicting the catalog examples.
         *
         * @param path a path the walk reached
         * @return whether the glob matches it
         */
        boolean matches(Path path) {
            return matcher.matches(start.relativize(path)) || matcher.matches(path);
        }
    }

    private final Query                 query;
    private final LoggingCommandSupport log;
    private final ProjectTreeWalk       treeWalk;
    private final List<GlobMatch>       matches = new ArrayList<>();

    private int visitedDirs;
    private int visitedFiles;
    private int skippedDirs;

    private GlobWalk(Query query, LoggingCommandSupport log, ProjectTreeWalk treeWalk) {
        this.query    = query;
        this.log      = log;
        this.treeWalk = treeWalk;
    }

    /**
     * Walks the tree and returns what the glob matched, in the order the walk met it.
     *
     * @param query    what to look for, and where
     * @param maxDepth how deep to go, as {@link Files#walkFileTree} counts it
     * @param log      where the walk's tallies are recorded
     * @param treeWalk which directories below the start the walk skips
     * @return the matches, unmodifiable
     * @throws IOException if the walk cannot start
     */
    static List<GlobMatch> run(Query query, int maxDepth, LoggingCommandSupport log,
                               ProjectTreeWalk treeWalk) throws IOException {
        GlobWalk walk = new GlobWalk(query, log, treeWalk);
        Files.walkFileTree(query.start(), EnumSet.noneOf(FileVisitOption.class), maxDepth, walk);
        walk.logTallies();
        return Collections.unmodifiableList(walk.matches);
    }

    @Override
    public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
        visitedDirs++;
        String dirName = dir.getFileName() != null ? dir.getFileName().toString() : "";
        // Never skip the explicitly-provided start directory, even if it is hidden; only prune
        // hidden/excluded *sub*directories below it.
        if (!dir.equals(query.start()) && treeWalk.isPrunedName(dirName)) {
            skippedDirs++;
            return FileVisitResult.SKIP_SUBTREE;
        }
        if (query.includeDirs() && query.matches(dir)) {
            matches.add(GlobMatch.of(dir, attrs));
        }
        return FileVisitResult.CONTINUE;
    }

    @Override
    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
        visitedFiles++;
        if (query.matches(file)) {
            matches.add(GlobMatch.of(file, attrs));
        }
        return FileVisitResult.CONTINUE;
    }

    @Override
    public FileVisitResult visitFileFailed(Path file, IOException exc) {
        log.logWarning("File access error", String.format("Skipping unreadable path: %s (%s)", file, exc.getMessage()));
        return FileVisitResult.CONTINUE;
    }

    private void logTallies() {
        log.logDataProcessing("file_tree", "directories visited", visitedDirs, 0);
        log.logDataProcessing("file_tree", "directories skipped", skippedDirs, 0);
        log.logDataProcessing("file_tree", "files examined", visitedFiles, 0);
        log.logDataProcessing("search", "pattern matches", matches.size(), 0);
    }
}
