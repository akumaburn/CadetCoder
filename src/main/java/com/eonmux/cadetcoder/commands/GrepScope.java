package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.util.ProjectTreeWalk;

import java.nio.file.Path;
import java.nio.file.PathMatcher;

/**
 * Where a search looks, and what it looks at once it is there.
 *
 * <p>Which directories are never descended into is not here: it is one rule for every walk in this
 * tool, read from {@code indexing.excludePatterns} by
 * {@link com.eonmux.cadetcoder.util.ProjectTreeWalk}. Carried as a field, it was a copy taken when
 * the search started and compared for equality, so a configured pattern like {@code build-.*}
 * excluded a directory from the index and from nothing else.</p>
 *
 * <p>The {@code --include} glob is carried both compiled and as the caller wrote it. A
 * {@link PathMatcher} answers only about whole paths, and pruning has to ask something a matcher
 * cannot be asked: whether the caller named a particular directory rather than reaching it through
 * a wildcard.</p>
 *
 * @param start       the search root, absolute and normalised
 * @param maxDepth    how deep below the root to go
 * @param includeGlob the {@code --include} glob as written, or {@code null} for everything
 * @param include     the compiled {@code --include} glob, or {@code null} for everything
 * @param exclude     the compiled {@code --exclude} glob, or {@code null} for nothing
 */
record GrepScope(Path start, int maxDepth, String includeGlob, PathMatcher include,
                 PathMatcher exclude) {

    /** The option that names the directory to search, in its inline form. */
    private static final String INLINE_PATH = "--path=";

    /**
     * The directory an argument vector asks {@code grep} to search, when it names one.
     *
     * <p>Reads {@code -p}, {@code --path} and {@code --path=}, as the options are parsed; a later
     * one wins, and {@code --} ends the options.</p>
     *
     * @param args the argument vector
     * @return the directory as written, or {@code null} when the search is of the working directory
     */
    static String rootNamedIn(String[] args) {
        String root = null;
        for (int i = 0; args != null && i < args.length && !"--".equals(args[i]); i++) {
            String token = args[i];
            if (namesPathNext(token) && i + 1 < args.length) {
                root = args[++i];
            } else if (token != null && token.startsWith(INLINE_PATH)) {
                root = token.substring(INLINE_PATH.length());
            }
        }
        return root == null || root.isBlank() ? null : root;
    }

    /** Whether a token is the option whose value is the next token. */
    private static boolean namesPathNext(String token) {
        return "-p".equals(token) || "--path".equals(token);
    }

    /**
     * Whether a subdirectory is skipped.
     *
     * <p>Never the explicitly-provided start directory, even when it is hidden -- {@code grep foo -p
     * .github} names the directory it wants -- so only hidden and excluded SUBdirectories go.</p>
     *
     * @param dir      a directory the walk is about to enter
     * @param treeWalk what a walk of the project skips
     * @return whether the walk leaves it alone
     */
    boolean prunes(Path dir, ProjectTreeWalk treeWalk) {
        if (dir.equals(start)) {
            return false;
        }
        String name = dir.getFileName() != null ? dir.getFileName().toString() : "";
        return treeWalk.isPrunedName(name) && !namedByInclude(name);
    }

    /**
     * Whether the {@code --include} glob spells this directory's name out as a path segment.
     *
     * <h2>Why naming a directory lifts the pruning of it</h2>
     *
     * <p>Pruning is there so an ordinary search does not wade through {@code .git}, {@code target}
     * and {@code node_modules} on the way to the project's own files. It was never meant to
     * overrule a caller who asks for one of them by name, and {@code --include ".github/**"} is a
     * caller asking. A wildcard is not: {@code **}{@code /*.yml} says nothing about which
     * directories are wanted, so it still leaves the hidden ones alone -- and the skip is reported
     * either way, which is what tells the caller the directory is there to be named.</p>
     */
    private boolean namedByInclude(String name) {
        if (includeGlob == null || name.isEmpty()) {
            return false;
        }
        for (String segment : includeGlob.split("[/\\\\]")) {
            if (segment.equals(name)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the caller's own globs keep a file in the search.
     *
     * @param target the file relative to the search root, or its bare name
     * @return whether {@code --include} admits it and {@code --exclude} does not turn it away
     */
    boolean globsAdmit(Path target) {
        if (include != null && !include.matches(target)) {
            return false;
        }
        return exclude == null || !exclude.matches(target);
    }
}
