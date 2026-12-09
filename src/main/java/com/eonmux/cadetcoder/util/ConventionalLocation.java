package com.eonmux.cadetcoder.util;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

/**
 * Where projects conventionally keep a file or directory a stand-in path names, for
 * {@link PlaceholderPath} to fall back on when a search of the project finds nothing by name.
 *
 * <p>Every location is relative to the project root it is given, and is answered relative to it.</p>
 *
 * <p>Stateless, and safe to use from any thread.</p>
 */
final class ConventionalLocation {

    /** Where a Java file of a given name conventionally lives, most likely first. */
    private static final List<String> JAVA_SOURCE_ROOTS = List.of("src/main/java", "src/test/java", ".");

    private ConventionalLocation() {
    }

    /** Where a Java file of this name conventionally lives, or {@code originalPath} when nowhere. */
    static String ofJavaFile(String fileName, String originalPath, Path root) {
        if (!fileName.endsWith(".java")) {
            return originalPath;
        }
        for (String sourceRoot : JAVA_SOURCE_ROOTS) {
            Path path = Paths.get(sourceRoot).resolve(fileName).normalize();
            if (Files.exists(root.resolve(path))) {
                return path.toString();
            }
        }
        Path directory = Paths.get(originalPath).getParent();
        Path inPackage = directory != null ? packagePath(directory.toString()) : null;
        Path file      = inPackage != null ? inPackage.resolve(fileName) : null;
        return file != null && Files.exists(root.resolve(file)) ? file.toString() : originalPath;
    }

    /**
     * Where a directory of this name conventionally lives, when this project actually has it.
     *
     * @param dirName      the last segment of the path that was asked for
     * @param originalPath the path that was asked for, returned when nothing better exists
     * @param root         the project root the conventional locations are under
     * @return a real directory relative to {@code root}, or {@code originalPath}
     */
    static String ofDirectory(String dirName, String originalPath, Path root) {
        for (Convention convention : CONVENTIONS) {
            String found = convention.appliesTo(dirName, originalPath)
                           ? firstExisting(convention.locations(), root) : null;
            if (found != null) {
                return found;
            }
        }
        String fromPackage = packageDirectory(originalPath, root);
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

    /** The first of these that is a directory under {@code root}, or {@code null}. */
    private static String firstExisting(List<String> candidates, Path root) {
        for (String candidate : candidates) {
            if (Files.isDirectory(root.resolve(candidate))) {
                return candidate;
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
    private static String packageDirectory(String originalPath, Path root) {
        Path resolved = packagePath(originalPath);
        return resolved != null && Files.isDirectory(root.resolve(resolved)) ? resolved.toString() : null;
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
