package com.eonmux.cadetcoder.util;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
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
 * <p>Stateless, and safe to use from any thread.</p>
 */
public final class PlaceholderPath {

    /** How far below the working directory a named directory is looked for. */
    private static final int SEARCH_DEPTH = 3;

    /** Where a Java file of a given name conventionally lives, most likely first. */
    private static final List<String> JAVA_SOURCE_ROOTS = List.of("src/main/java", "src/test/java", ".");

    private PlaceholderPath() {}

    /**
     * The directory to actually search or list.
     *
     * @param path     what was asked for, or {@code null} for the working directory
     * @param warn     where to report a search that could not be run
     * @param treeWalk what the search for a directory of the same name skips
     * @return the path as given when it exists, otherwise the best real path found for it
     */
    public static String resolvedDirectory(String path, Consumer<String> warn, ProjectTreeWalk treeWalk) {
        if (path == null) {
            return ".";
        }
        if (Files.exists(Paths.get(path)) || !looksLikeStandIn(path)) {
            return path;
        }
        String dirName = Paths.get(path).getFileName().toString();
        String found   = directoryNamed(dirName, warn, treeWalk);
        return found != null ? found : conventionalDirectory(dirName, path);
    }

    /**
     * The file to actually read.
     *
     * @param path     what was asked for
     * @param warn     where to report a search that could not be run
     * @param treeWalk what the search for a file of the same name skips
     * @return the path as given when it exists or is no stand-in for a file, otherwise the
     *         project's file of that name, or the path as given when the project has none
     */
    public static String resolvedFile(String path, Consumer<String> warn, ProjectTreeWalk treeWalk) {
        Objects.requireNonNull(path, "path");
        if (Files.exists(Paths.get(path)) || !(hasAnExampleShape(path) || namesAJavaFile(path))) {
            return path;
        }
        String fileName = Paths.get(path).getFileName().toString();
        String found    = fileNamed(fileName, warn, treeWalk);
        return found != null ? found : conventionalJavaPath(fileName, path);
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
     * The first directory of this name within {@value #SEARCH_DEPTH} levels of the working
     * directory, or {@code null} when there is none.
     */
    private static String directoryNamed(String dirName, Consumer<String> warn,
                                         ProjectTreeWalk treeWalk) {
        try {
            return treeWalk.firstDirectoryNamed(Paths.get("."), dirName, SEARCH_DEPTH);
        } catch (IOException e) {
            warn.accept("Error searching for directory: " + e.getMessage());
            return null;
        }
    }

    /** The first file of this name in the project, or {@code null} when there is none. */
    private static String fileNamed(String fileName, Consumer<String> warn, ProjectTreeWalk treeWalk) {
        try {
            return treeWalk.firstFileNamed(Paths.get("."), fileName);
        } catch (IOException e) {
            warn.accept("Error searching for file: " + e.getMessage());
            return null;
        }
    }

    /** Where a Java file of this name conventionally lives, or {@code originalPath} when nowhere. */
    private static String conventionalJavaPath(String fileName, String originalPath) {
        if (!fileName.endsWith(".java")) {
            return originalPath;
        }
        for (String root : JAVA_SOURCE_ROOTS) {
            Path path = Paths.get(root).resolve(fileName);
            if (Files.exists(path)) {
                return path.toString();
            }
        }
        Path directory = Paths.get(originalPath).getParent();
        Path inPackage = directory != null ? packagePath(directory.toString()) : null;
        Path file      = inPackage != null ? inPackage.resolve(fileName) : null;
        return file != null && Files.exists(file) ? file.toString() : originalPath;
    }

    /**
     * Where a directory of this name conventionally lives, when this project actually has it.
     *
     * @param dirName      the last segment of the path that was asked for
     * @param originalPath the path that was asked for, returned when nothing better exists
     * @return a real directory, or {@code originalPath}
     */
    private static String conventionalDirectory(String dirName, String originalPath) {
        for (Convention convention : CONVENTIONS) {
            String found = convention.appliesTo(dirName, originalPath)
                           ? firstExisting(convention.locations()) : null;
            if (found != null) {
                return found;
            }
        }
        String fromPackage = packageDirectory(originalPath);
        return fromPackage != null ? fromPackage : originalPath;
    }

    /**
     * Where projects conventionally keep a directory that a stand-in path names.
     *
     * @param name      the directory name the stand-in mentions
     * @param locations where such a directory is usually found, most likely first
     */
    private record Convention(String name, List<String> locations) {

        /** Whether a stand-in path asks for this directory, by its last segment or anywhere in it. */
        boolean appliesTo(String dirName, String originalPath) {
            return dirName.equals(name) || originalPath.contains(name);
        }
    }

    /** The conventions, in the order they are tried. */
    private static final List<Convention> CONVENTIONS = List.of(
            new Convention("src", List.of("src")),
            new Convention("test", List.of("src/test", "test", "tests")),
            new Convention("java", List.of("src/main/java", "src/java")));

    /** The first of these that exists and is a directory, or {@code null}. */
    private static String firstExisting(List<String> candidates) {
        for (String candidate : candidates) {
            Path path = Paths.get(candidate);
            if (Files.exists(path) && Files.isDirectory(path)) {
                return path.toString();
            }
        }
        return null;
    }

    /**
     * The source directory a Java package name points at, when the path carries one.
     *
     * <p>A path like {@code found_path/com/eonmux/cadetcoder} names a package, not a directory: the
     * package part of it does exist, under {@code src/main/java}.</p>
     */
    private static String packageDirectory(String originalPath) {
        Path resolved = packagePath(originalPath);
        return resolved != null && Files.isDirectory(resolved) ? resolved.toString() : null;
    }

    /**
     * The path under {@code src/main/java} of the package the original path names, from its first
     * {@code com} or {@code org} segment on.
     *
     * @return that path, or {@code null} when the original path names no such package
     */
    private static Path packagePath(String originalPath) {
        if (!originalPath.contains("com/") && !originalPath.contains("org/")) {
            return null;
        }
        StringBuilder packagePath   = new StringBuilder();
        boolean       insidePackage = false;
        for (String part : originalPath.split("/")) {
            if (insidePackage || part.equals("com") || part.equals("org")) {
                insidePackage = true;
                packagePath.append(part).append("/");
            }
        }
        return insidePackage ? Paths.get("src/main/java").resolve(packagePath.toString()) : null;
    }
}
