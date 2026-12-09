package com.eonmux.cadetcoder.util;

import java.io.IOException;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Whether a directory encountered during a project walk should be skipped.
 *
 * <h2>Why the start directory is the whole point</h2>
 *
 * <p>Every project walk in this codebase starts at {@code Paths.get(".")}, and
 * {@code Paths.get(".").getFileName()} is {@code "."} -- which {@code startsWith(".")}. A
 * predicate that tests the name without exempting the directory the walk begins at prunes the
 * start directory and visits <em>nothing</em>; it does not fail, it reports "not found" for every
 * input, which is indistinguishable from an honest miss. Copies of it fixed one at a time hide the
 * ones that were not.</p>
 *
 * <p>So this is the one copy, and the start directory is never pruned, whatever it is called.</p>
 *
 * <p>Every instance built over a run's indexing settings reads them afresh at each walk, so every
 * walk of the run agrees on what is excluded.</p>
 *
 * <p>Thread-safe: the compiled exclude list is read and replaced under the instance's lock.</p>
 */
public final class ProjectTreeWalk {

    /**
     * Directories whose contents are build output or vendored dependencies.
     *
     * <p>Not a security boundary -- these are skipped because searching them wastes time and buries
     * the project's own files, not because reading them would be unsafe.</p>
     */
    private static final Set<String> BUILD_OUTPUT_DIRECTORIES =
            Set.of("target", "build", "node_modules", "dist", "out", "bin", "obj");

    /** The exclude list, followed as it stands at each walk. */
    private final WalkExclusions exclusions;

    /** The configured array the {@link #compiled} list was built from; null until one is. */
    private String[]        compiledFor;
    /** {@link #compiledFor}, compiled. Patterns are matched per directory, so this is not rebuilt. */
    private List<Exclusion> compiled = List.of();

    /**
     * @param exclusions what a walk skips: the indexing settings, whose {@code excludePatterns}
     *                   name it
     */
    public ProjectTreeWalk(WalkExclusions exclusions) {
        this.exclusions = Objects.requireNonNull(exclusions, "exclusions");
    }

    /**
     * The directory names a project walk treats as build output or vendored dependencies.
     *
     * <p>Exposed so a caller that cannot use {@link #isPruned} -- because it matches names against
     * user-configured patterns rather than walking paths -- still derives its list from here rather
     * than restating it. Hidden directories are not in this set: they are pruned by the leading
     * dot, which is a rule about the name rather than a name of its own.</p>
     *
     * @return an immutable set of directory names
     */
    public static Set<String> buildOutputDirectories() {
        return BUILD_OUTPUT_DIRECTORIES;
    }

    /**
     * Whether a walk that began at {@code startPath} should skip {@code directory}.
     *
     * @param startPath where the walk began; never pruned, so a project inside a hidden or
     *                  build-named directory is still searchable
     * @param directory the directory the visitor is about to descend into
     * @return {@code true} to skip the subtree
     */
    public boolean isPruned(Path startPath, Path directory) {
        if (directory == null || directory.equals(startPath)) {
            return false;
        }
        Path name = directory.getFileName();
        if (name == null) {
            return false;
        }
        return isPrunedName(name.toString());
    }

    /**
     * Walks {@code start} for the first file of exactly this name.
     *
     * @param start    the directory to walk
     * @param fileName the name to look for
     * @return where it is, or {@code null} when that directory does not have one
     * @throws IOException if a directory of the walk cannot be read
     */
    public String firstFileNamed(Path start, String fileName) throws IOException {
        FirstNamed search = new FirstNamed(start, fileName, Kind.FILE);
        Files.walkFileTree(start, search);
        return search.found;
    }

    /**
     * Walks {@code start}, at most {@code maxDepth} levels down, for the first directory of exactly
     * this name.
     *
     * @param start    the directory to walk
     * @param dirName  the name to look for
     * @param maxDepth how many levels below {@code start} are looked at
     * @return where it is, or {@code null} when there is none that close
     * @throws IOException if a directory of the walk cannot be read
     */
    public String firstDirectoryNamed(Path start, String dirName, int maxDepth) throws IOException {
        FirstNamed search = new FirstNamed(start, dirName, Kind.DIRECTORY);
        Files.walkFileTree(start, EnumSet.noneOf(FileVisitOption.class), maxDepth, search);
        return search.found;
    }

    /** What a {@link FirstNamed} walk is looking for. */
    private enum Kind { FILE, DIRECTORY }

    /**
     * Stops at the first entry of the kind and name searched for, skipping what this walk prunes.
     *
     * <p>Not thread-safe; one instance serves one walk.</p>
     */
    private final class FirstNamed extends SimpleFileVisitor<Path> {
        private final Path   start;
        private final String name;
        private final Kind   kind;
        private       String found;

        FirstNamed(Path start, String name, Kind kind) {
            this.start = start;
            this.name  = name;
            this.kind  = kind;
        }

        @Override
        public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
            if (isPruned(start, dir)) {
                return FileVisitResult.SKIP_SUBTREE;
            }
            return kind == Kind.DIRECTORY ? stopAtMatch(dir) : FileVisitResult.CONTINUE;
        }

        @Override
        public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
            return kind == Kind.FILE ? stopAtMatch(file) : FileVisitResult.CONTINUE;
        }

        private FileVisitResult stopAtMatch(Path entry) {
            Path entryName = entry.getFileName();
            if (entryName != null && entryName.toString().equals(name)) {
                found = entry.toString();
                return FileVisitResult.TERMINATE;
            }
            return FileVisitResult.CONTINUE;
        }
    }

    /**
     * Whether a single path component names a directory a project walk skips.
     *
     * <p>{@code "."} and {@code ".."} are relative-path components, not hidden directories, and are
     * never pruned by name.</p>
     *
     * @param name one path component
     * @return {@code true} when a directory of that name is skipped
     */
    public boolean isPrunedName(String name) {
        if (name == null || name.isEmpty() || name.equals(".") || name.equals("..")) {
            return false;
        }
        return name.charAt(0) == '.' || isExcludedName(name);
    }

    /**
     * Whether a directory name is one the user has excluded.
     *
     * <h2>Why this is not simply the list above</h2>
     *
     * <p>Thirteen places in this tool walk the project tree. Four of them read
     * {@code indexing.excludePatterns} and the rest used the list written here, which is only the
     * SHIPPED value of that setting. The two agreed until somebody changed the setting, and then
     * {@code grep} skipped a directory that {@code read}, {@code edit}, {@code refactor} and the
     * agent's own file search still walked into -- with nothing to show for it but inconsistent
     * results between commands that describe themselves as searching the same project.</p>
     *
     * <p>Held apart from {@link #isPrunedName} because hidden directories are a separate rule that
     * a caller may want to lift on its own: {@code ls -a} shows what starts with a dot, and shows
     * it whatever the exclude list says, because the user asked for it by name.</p>
     *
     * @param name one path component
     * @return {@code true} when a directory of that name is excluded by configuration
     */
    public boolean isExcludedName(String name) {
        if (name == null || name.isEmpty()) {
            return false;
        }
        for (Exclusion exclusion : exclusions()) {
            if (exclusion.matches(name)) {
                return true;
            }
        }
        return false;
    }

    /** One configured pattern, resolved once into the way it will be matched. */
    private record Exclusion(Pattern regex, String literal) {

        /**
         * @param pattern a configured pattern
         * @return it as a regular expression, or as a literal name when it is not valid regex
         */
        static Exclusion of(String pattern) {
            try {
                return new Exclusion(Pattern.compile(pattern), pattern);
            } catch (PatternSyntaxException notRegex) {
                // "*.tmp" is what a person writes when they mean a glob. Refusing it would make a
                // walk fail over a setting; ignoring it would silently stop excluding something.
                return new Exclusion(null, pattern);
            }
        }

        boolean matches(String name) {
            return regex != null ? regex.matcher(name).matches() : literal.equals(name);
        }
    }

    /**
     * The exclude list, compiled, rebuilt only when the configuration has changed.
     *
     * @return one entry per configured pattern
     */
    private synchronized List<Exclusion> exclusions() {
        String[] configured = configuredPatterns();
        if (!Arrays.equals(configured, compiledFor)) {
            List<Exclusion> rebuilt = new ArrayList<>(configured.length);
            for (String pattern : configured) {
                if (pattern != null && !pattern.isBlank()) {
                    rebuilt.add(Exclusion.of(pattern));
                }
            }
            compiled    = List.copyOf(rebuilt);
            compiledFor = configured;
        }
        return compiled;
    }

    /**
     * What the user's configuration says to exclude.
     *
     * @return the configured patterns, compared with the last ones compiled on every walk, so a
     *         change made with {@code config indexing.excludePatterns} applies to the next walk
     */
    private String[] configuredPatterns() {
        return exclusions.getExcludePatterns();
    }
}
