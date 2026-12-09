package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.util.ProjectTreeWalk;

import java.io.IOException;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.EnumSet;

/**
 * The outline of a project that {@code edit} shows the model next to the snippets the search
 * returned: one line per directory and file, a few levels deep, bounded in how many files it
 * names.
 *
 * <p>Not thread-safe; each {@link #of(Path, ProjectTreeWalk)} call walks with an instance of its
 * own.</p>
 */
final class SourceTree extends SimpleFileVisitor<Path> {

    /** How many directory levels below the root are walked. */
    private static final int MAX_DEPTH = 3;

    /** How many files are visited before the outline stops and says it was cut short. */
    private static final int MAX_FILES = 100;

    private final Path            root;
    private final ProjectTreeWalk treeWalk;
    private final StringBuilder   tree = new StringBuilder();
    private int                   filesVisited;

    private SourceTree(Path root, ProjectTreeWalk treeWalk) {
        this.root     = root;
        this.treeWalk = treeWalk;
    }

    /**
     * Outlines the project under {@code root}.
     *
     * @param root     the directory to outline
     * @param treeWalk which directories the outline leaves out
     * @return one {@code "- name"} line per directory and visible file, followed by a note when the
     *         file limit was reached; or a sentence saying why the tree could not be read
     */
    static String of(Path root, ProjectTreeWalk treeWalk) {
        SourceTree walk = new SourceTree(root, treeWalk);
        try {
            Files.walkFileTree(root, EnumSet.noneOf(FileVisitOption.class), MAX_DEPTH, walk);
        } catch (IOException e) {
            return "Error retrieving source tree: " + e.getMessage();
        }
        if (walk.filesVisited > MAX_FILES) {
            walk.tree.append("\n... (truncated - too many files)\n");
        }
        return walk.tree.toString();
    }

    @Override
    public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
        // The start directory is never pruned, so a project that lives in a hidden directory still
        // has a source tree. Asking Files.isHidden before that exemption pruned the root itself and
        // produced an empty tree, which the model then read as an empty project.
        if (treeWalk.isPruned(root, dir)) {
            return FileVisitResult.SKIP_SUBTREE;
        }
        if (!dir.equals(root)) {
            tree.append("- ").append(root.relativize(dir)).append("/\n");
        }
        return FileVisitResult.CONTINUE;
    }

    @Override
    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
        filesVisited++;
        if (filesVisited > MAX_FILES) {
            return FileVisitResult.TERMINATE;
        }
        if (isShown(file)) {
            tree.append("- ").append(root.relativize(file)).append("\n");
        }
        return FileVisitResult.CONTINUE;
    }

    /**
     * Whether a file belongs in the outline.
     *
     * @param file the file visited
     * @return {@code false} for a hidden file, and for one whose hidden attribute cannot be read:
     *         the outline is a hint to the model, and one file left out of it costs less than a
     *         walk abandoned over it
     */
    private static boolean isShown(Path file) {
        try {
            return !Files.isHidden(file);
        } catch (IOException unreadable) {
            return false;
        }
    }
}
