package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;

/**
 * Points out files that share a new write target's name elsewhere under its nearest existing
 * directory, such as {@code sub/output.txt} when {@code output.txt} is about to be created, so a
 * mistyped target is visible before the write.
 *
 * <p>Purely informational: the write still goes to the path the caller named. The scan is bounded
 * in depth and in files visited, skips the directories a project walk prunes, and a failed scan
 * is logged and leaves the write to go ahead.</p>
 *
 * <p>Immutable; as thread-safe as the log it was given.</p>
 */
final class SameNameSuggestions {

    private static final int MAX_SUGGESTIONS = 3;
    private static final int SEARCH_DEPTH    = 5;
    private static final int SEARCH_LIMIT    = 5000;

    private final CommandLog      log;
    /** What the search for files of the same name skips. */
    private final ProjectTreeWalk treeWalk;

    /**
     * @param log      the command's log, which records what was found or why the scan failed
     * @param treeWalk what the search for files of the same name skips
     */
    SameNameSuggestions(CommandLog log, ProjectTreeWalk treeWalk) {
        this.log      = log;
        this.treeWalk = treeWalk;
    }

    /**
     * Prints a hint for each file found with the target's name, if any.
     *
     * @param target     the absolute target path, known not to exist
     * @param currentDir the working directory, against which suggestions are shown
     */
    void print(Path target, Path currentDir) {
        List<Path> suggestions = find(target);
        if (suggestions.isEmpty()) {
            return;
        }
        log.step("Path suggestion", "Similar file(s) found for " + target + ": " + suggestions);
        OutputFormatter.printInfo("A file with the same name already exists elsewhere:");
        for (Path suggestion : suggestions) {
            OutputFormatter.printInfo("  did you mean '" + displayPath(suggestion, currentDir) + "'?");
        }
        OutputFormatter.printInfo("Creating '" + target + "' as given; the supplied path is never rewritten.");
    }

    private List<Path> find(Path target) {
        Path base = target.getParent();
        while (base != null && !Files.isDirectory(base)) {
            base = base.getParent();
        }
        if (base == null) {
            return Collections.emptyList();
        }
        SameNameVisitor visitor = new SameNameVisitor(base, target, treeWalk);
        try {
            Files.walkFileTree(base, EnumSet.noneOf(FileVisitOption.class), SEARCH_DEPTH, visitor);
        } catch (IOException | SecurityException e) {
            log.warning("Path suggestion", "Error searching for similar files: " + e.getMessage());
            return Collections.emptyList();
        }
        return visitor.found();
    }

    /** A suggestion relative to the working directory when it lies inside it, else as found. */
    private static String displayPath(Path path, Path currentDir) {
        Path normalizedDir  = currentDir.toAbsolutePath().normalize();
        Path normalizedFile = path.toAbsolutePath().normalize();
        if (normalizedFile.startsWith(normalizedDir)) {
            return "." + File.separator + normalizedDir.relativize(normalizedFile);
        }
        return path.toString();
    }

    /** Collects files named like the target. Not thread-safe; serves one walk. */
    private static final class SameNameVisitor extends SimpleFileVisitor<Path> {

        private final Path            searchRoot;
        private final Path            target;
        private final String          fileName;
        private final ProjectTreeWalk treeWalk;
        private final List<Path>      found = new ArrayList<>();
        private int                   visited;

        SameNameVisitor(Path searchRoot, Path target, ProjectTreeWalk treeWalk) {
            this.searchRoot = searchRoot;
            this.target     = target;
            this.fileName   = target.getFileName().toString();
            this.treeWalk   = treeWalk;
        }

        List<Path> found() {
            return Collections.unmodifiableList(found);
        }

        @Override
        public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
            return treeWalk.isPruned(searchRoot, dir) ? FileVisitResult.SKIP_SUBTREE
                                                      : FileVisitResult.CONTINUE;
        }

        @Override
        public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
            if (++visited > SEARCH_LIMIT) {
                return FileVisitResult.TERMINATE;
            }
            if (file.getFileName().toString().equals(fileName) && !file.equals(target)) {
                found.add(file);
                if (found.size() >= MAX_SUGGESTIONS) {
                    return FileVisitResult.TERMINATE;
                }
            }
            return FileVisitResult.CONTINUE;
        }

        @Override
        public FileVisitResult visitFileFailed(Path file, IOException exc) {
            return FileVisitResult.CONTINUE;
        }
    }
}
