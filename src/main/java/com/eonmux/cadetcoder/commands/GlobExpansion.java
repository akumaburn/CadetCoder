package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.logging.ObservabilityLogger;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

/**
 * The files a list of path arguments names, with each glob expanded against the working directory.
 *
 * <p>An argument containing {@code *} or {@code ?} is a glob; anything else is passed through
 * untouched, so that {@link ReadCommand}'s own resolution (including its "did you mean" search for a
 * path that does not exist) still applies. Glob matches are sorted so the same call produces the
 * same order every time.</p>
 *
 * @param resolved  the files to read, in order and without duplicates
 * @param unmatched the globs that matched nothing, as written
 */
record GlobExpansion(List<String> resolved, List<String> unmatched) {

    private static final ObservabilityLogger LOG = ObservabilityLogger.forCommand(MultiReadCommand.class);

    /** Directory depth a glob argument may descend. */
    private static final int GLOB_MAX_DEPTH = 25;

    /**
     * @param resolved  the files to read, in order and without duplicates
     * @param unmatched the globs that matched nothing, as written
     */
    GlobExpansion {
        resolved  = List.copyOf(resolved);
        unmatched = List.copyOf(unmatched);
    }

    /**
     * Expands the requested arguments into an ordered, de-duplicated file list.
     *
     * @param requested the raw path arguments
     * @return the expansion, never {@code null}
     */
    static GlobExpansion of(List<String> requested) {
        Set<String>  seen      = new LinkedHashSet<>();
        List<String> unmatched = new ArrayList<>();
        for (String argument : requested) {
            if (!isGlob(argument)) {
                seen.add(argument);
                continue;
            }
            List<String> matches = expandGlob(argument);
            if (matches.isEmpty()) {
                unmatched.add(argument);
            } else {
                seen.addAll(matches);
            }
        }
        return new GlobExpansion(new ArrayList<>(seen), unmatched);
    }

    /** @return {@code true} when the argument should be treated as a glob rather than a literal path */
    private static boolean isGlob(String argument) {
        return argument.indexOf('*') >= 0 || argument.indexOf('?') >= 0;
    }

    /**
     * Expands one glob against the working directory.
     *
     * <p>The walk starts at the longest wildcard-free leading directory of the pattern, so
     * {@code src/main/**}{@code /*.java} does not walk the whole tree. Matching is done on the path
     * spelled the same way the pattern is (relative for a relative pattern), which is what a user
     * types and what {@code glob} already does.</p>
     */
    private static List<String> expandGlob(String pattern) {
        List<String> matches = new ArrayList<>();
        try {
            Path                workingDir = Paths.get(System.getProperty("user.dir"));
            UnaryOperator<Path> spelled    = spellingOf(pattern, workingDir);
            PathMatcher         matcher    = FileSystems.getDefault().getPathMatcher("glob:" + pattern);
            Path                base       = workingDir.resolve(literalPrefix(pattern)).normalize();
            if (!Files.isDirectory(base)) {
                return matches;
            }
            try (Stream<Path> walk = Files.walk(base, GLOB_MAX_DEPTH)) {
                walk.filter(Files::isRegularFile).map(spelled).filter(matcher::matches)
                    .forEach(candidate -> matches.add(candidate.toString()));
            }
        } catch (IOException | RuntimeException e) {
            // One argument of the batch: a bad pattern, an unreadable directory, or anything else
            // that stops the expansion yields the matches found so far; the caller reports an
            // argument that matched nothing rather than aborting the whole batch.
            LOG.debug("multiread", "Glob expansion failed for '" + pattern + "': " + e);
        }
        matches.sort(String::compareTo);
        return matches;
    }

    /** How a found file is spelled for matching: absolute for an absolute pattern, else relative. */
    private static UnaryOperator<Path> spellingOf(String pattern, Path workingDir) {
        if (Paths.get(pattern).isAbsolute()) {
            return file -> file.toAbsolutePath().normalize();
        }
        return file -> workingDir.relativize(file.toAbsolutePath().normalize());
    }

    /** @return the leading portion of {@code pattern} up to the first wildcard-bearing segment */
    static String literalPrefix(String pattern) {
        // An absolute pattern keeps its leading '/'. Without it, /data/*.md was walked as
        // ./data under the working directory and matched nothing.
        StringBuilder prefix = new StringBuilder(pattern.startsWith("/") ? "/" : "");
        for (String segment : pattern.split("/")) {
            if (segment.isEmpty()) {
                continue;
            }
            if (isGlob(segment)) {
                break;
            }
            if (prefix.length() > 0 && prefix.charAt(prefix.length() - 1) != '/') {
                prefix.append('/');
            }
            prefix.append(segment);
        }
        return prefix.length() == 0 ? "." : prefix.toString();
    }
}
