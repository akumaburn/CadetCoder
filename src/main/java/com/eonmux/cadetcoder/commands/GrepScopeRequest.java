package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.PlaceholderPath;

import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.Paths;
import java.util.Optional;

/**
 * Where a search was asked to look, as the caller wrote it, before it becomes a {@link GrepScope}.
 *
 * <p>Each value is checked on its own and corrected where a usable reading exists, saying so: an
 * empty path is the current directory, a negative depth is no limit, and an empty glob is no glob.
 * A search with something to correct still runs, because the correction is what the caller would
 * almost certainly have typed.</p>
 *
 * @param searchPath  the directory to search, as written
 * @param includeGlob the {@code --include} glob, or {@code null}
 * @param excludeGlob the {@code --exclude} glob, or {@code null}
 * @param maxDepth    how deep below the directory to go
 */
record GrepScopeRequest(String searchPath, String includeGlob, String excludeGlob, int maxDepth) {

    /** Where the checks are recorded in the command's log. */
    private static final String CHECKS = "validateParameters";

    /**
     * The request with each value checked, and corrected where it has to be.
     *
     * @param log where the corrections are recorded
     * @return a request whose values can all be used as they stand
     */
    GrepScopeRequest checked(LoggingCommandSupport log) {
        String path  = checkedPath(log);
        int    depth = checkedDepth(log);
        return new GrepScopeRequest(path, nonEmptyGlob(includeGlob, "Include", log),
                                    nonEmptyGlob(excludeGlob, "Exclude", log), depth);
    }

    private String checkedPath(LoggingCommandSupport log) {
        String path = searchPath;
        if (path == null || path.trim().isEmpty()) {
            log.logErrorQuietly(CHECKS, "Search path is empty");
            OutputFormatter.printError("Search path cannot be empty");
            OutputFormatter.printInfo("Using current directory (.) as fallback");
            path = ".";
        }
        // Not a failure: the walk reports a path that is really missing, and says so better.
        if (!Files.exists(Paths.get(path))) {
            log.logWarning(CHECKS, "Search path does not exist: " + path);
            OutputFormatter.printWarning("Search path does not exist: " + path);
            if (PlaceholderPath.looksLikeStandIn(path)) {
                OutputFormatter.printInfo("The path appears to be a placeholder. Try using an actual path like 'src' or '.'");
            } else {
                OutputFormatter.printInfo("Check if the path exists or try using a different path");
            }
        }
        return path;
    }

    private int checkedDepth(LoggingCommandSupport log) {
        if (maxDepth >= 0) {
            return maxDepth;
        }
        log.logErrorQuietly(CHECKS, "Invalid max depth: " + maxDepth);
        OutputFormatter.printError("Max depth cannot be negative");
        OutputFormatter.printInfo("Using default max depth (unlimited)");
        return Integer.MAX_VALUE;
    }

    /** The glob, or {@code null} when it was given empty. */
    private static String nonEmptyGlob(String glob, String which, LoggingCommandSupport log) {
        if (glob == null || !glob.trim().isEmpty()) {
            return glob;
        }
        log.logWarning(CHECKS, which + " pattern is empty");
        OutputFormatter.printWarning(which + " pattern is empty, ignoring");
        return null;
    }

    /**
     * The scope this request describes, with its globs compiled.
     *
     * @param log where a glob that does not compile is recorded
     * @return the scope, or nothing when a glob does not compile; the caller has been told why
     */
    Optional<GrepScope> compiled(LoggingCommandSupport log) {
        // Normalised so relative-glob matching and the start-directory equality check behave
        // consistently even when the path is "." or contains "." / "..".
        Path start = Paths.get(searchPath).toAbsolutePath().normalize();
        try {
            FileSystem  fs      = FileSystems.getDefault();
            PathMatcher include = includeGlob != null ? fs.getPathMatcher("glob:" + includeGlob) : null;
            PathMatcher exclude = excludeGlob != null ? fs.getPathMatcher("glob:" + excludeGlob) : null;
            return Optional.of(new GrepScope(start, maxDepth, includeGlob, include, exclude));
        } catch (IllegalArgumentException e) {
            log.logErrorQuietly("execute", "Error setting up file pattern matchers", e);
            OutputFormatter.printError("Invalid file pattern: " + e.getMessage());
            if (includeGlob != null) {
                OutputFormatter.printInfo("Include pattern: " + includeGlob + " may be invalid");
            }
            if (excludeGlob != null) {
                OutputFormatter.printInfo("Exclude pattern: " + excludeGlob + " may be invalid");
            }
            OutputFormatter.printInfo("File patterns should be valid glob patterns like *.java or **/*.txt");
            return Optional.empty();
        }
    }
}
