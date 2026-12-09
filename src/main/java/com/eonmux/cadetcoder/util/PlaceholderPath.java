package com.eonmux.cadetcoder.util;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * A path a model wrote from memory, resolved to one this project actually has.
 *
 * <h2>Why a command repairs the path it was given</h2>
 *
 * <p>Most calls to {@code ls}, {@code grep} and {@code read} come from a model, and a model that
 * has not yet read the project writes the path it has seen in a thousand tutorials:
 * {@code path/to/src}, {@code src/main/java/com/example/Foo.java}, {@code found_path/}. Each of
 * those produces a run that finds nothing and reports no reason, which costs a turn and teaches the
 * model nothing. The name at the end is usually right, so the project is searched for it.</p>
 *
 * <h2>What is never repaired</h2>
 *
 * <p>A path that exists is left exactly as written -- that check comes first, before anything else
 * is asked. {@code src} and {@code test} are on the list because tutorials use them as stand-ins,
 * but they are also real directories in most projects, and a project that has them wants them
 * searched; a project with a real {@code com/example} package wants that package read. Every
 * command asks the existence question first and then the same list of example shapes, so a path
 * that one command uses as written is not silently redirected by another.</p>
 *
 * <h2>Where files and directories differ</h2>
 *
 * <p>A bare {@code Foo.java} says which file the model means but not where it is, so {@code read}
 * looks for it; it names no directory, so {@code grep} and {@code ls} report it as missing like any
 * other path. {@code src} and {@code test} stand in for directories only: {@code read} never looks
 * for a file of either name.</p>
 *
 * <h2>Where a relative path is</h2>
 *
 * <p>A relative path is asked about, searched for and answered relative to the project root the
 * caller gives, never the directory the process happened to start in. A path found for a relative
 * stand-in is given back relative to that root, so the caller resolves it against the same root
 * and prints it the way the question was written.</p>
 *
 * <p>Stateless, and safe to use from any thread.</p>
 */
public final class PlaceholderPath {

    /** How far below the project root a named directory is looked for. */
    private static final int SEARCH_DEPTH = 3;

    private PlaceholderPath() {}

    /**
     * The directory to actually search or list.
     *
     * @param path     what was asked for, or {@code null} for the project root
     * @param root     the project root a relative path is resolved against
     * @param warn     where to report a search that could not be run
     * @param treeWalk what the search for a directory of the same name skips
     * @return the path as given when it exists, otherwise the best real path found for it,
     *         relative to {@code root}
     */
    public static String resolvedDirectory(String path, Path root, Consumer<String> warn,
                                           ProjectTreeWalk treeWalk) {
        if (path == null) {
            return ".";
        }
        if (Files.exists(root.resolve(path)) || !looksLikeStandIn(path)) {
            return path;
        }
        String dirName = Paths.get(path).getFileName().toString();
        String found   = directoryNamed(dirName, root, warn, treeWalk);
        return found != null ? found : ConventionalLocation.ofDirectory(dirName, path, root);
    }

    /**
     * The file to actually read.
     *
     * @param path     what was asked for
     * @param root     the project root a relative path is resolved against
     * @param warn     where to report a search that could not be run
     * @param treeWalk what the search for a file of the same name skips
     * @return the path as given when it exists or is no stand-in for a file, otherwise the
     *         project's file of that name relative to {@code root}, or the path as given when the
     *         project has none
     */
    public static String resolvedFile(String path, Path root, Consumer<String> warn,
                                      ProjectTreeWalk treeWalk) {
        Objects.requireNonNull(path, "path");
        if (Files.exists(root.resolve(path)) || !(hasAnExampleShape(path) || namesAJavaFile(path))) {
            return path;
        }
        String fileName = Paths.get(path).getFileName().toString();
        String found    = fileNamed(fileName, root, warn, treeWalk);
        return found != null ? found : ConventionalLocation.ofJavaFile(fileName, path, root);
    }

    /**
     * Whether a path looks like a stand-in rather than somewhere in this project.
     *
     * <p>Asked by a caller that already knows the path does not exist, to decide whether to say
     * "no such directory" or "that looks like a placeholder".</p>
     *
     * @param path the path that was asked for
     * @return whether it has the shape of an example
     */
    public static boolean looksLikeStandIn(String path) {
        return hasAnExampleShape(path) || path.equals("src") || path.equals("test");
    }

    /** Whether the path has a shape tutorials use for any path, file or directory. */
    private static boolean hasAnExampleShape(String path) {
        return path.contains("/example/")
               || path.startsWith("path/to/")
               || path.startsWith("src/main/java/com/example/")
               || path.startsWith("found_path/")
               || path.contains("placeholder")
               || path.contains("example.")
               || path.contains("/path/to/");
    }

    /** Whether the path is a bare Java file name: the model knows the name, not where it is. */
    private static boolean namesAJavaFile(String path) {
        return path.contains(".java") && !path.contains("/");
    }

    /**
     * The first directory of this name within {@value #SEARCH_DEPTH} levels of the project root,
     * relative to it, or {@code null} when there is none.
     */
    private static String directoryNamed(String dirName, Path root, Consumer<String> warn,
                                         ProjectTreeWalk treeWalk) {
        try {
            return relativeTo(root, treeWalk.firstDirectoryNamed(root, dirName, SEARCH_DEPTH));
        } catch (IOException e) {
            warn.accept("Error searching for directory: " + e.getMessage());
            return null;
        }
    }

    /** The first file of this name in the project, relative to its root, or {@code null}. */
    private static String fileNamed(String fileName, Path root, Consumer<String> warn,
                                    ProjectTreeWalk treeWalk) {
        try {
            return relativeTo(root, treeWalk.firstFileNamed(root, fileName));
        } catch (IOException e) {
            warn.accept("Error searching for file: " + e.getMessage());
            return null;
        }
    }

    /** A path the walk found under {@code root}, as the root names it; {@code null} stays so. */
    private static String relativeTo(Path root, String found) {
        if (found == null) {
            return null;
        }
        String relative = root.relativize(Paths.get(found)).toString();
        return relative.isEmpty() ? "." : relative;
    }
}
