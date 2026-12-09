package com.eonmux.cadetcoder.security;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The files the person allowed one action to open, although the file rules refuse them.
 *
 * <h2>Why a grant and not a second rule</h2>
 *
 * <p>The person is asked before the action runs, or while it runs when the command finds the file
 * itself, as {@code edit} does. The command checks the file rules in
 * {@link SecurityValidator#isFileAccessAllowed} and {@link WritePathPolicy}, and without the grant
 * it would refuse what the person just allowed. The grant tells those checks that the person said
 * yes to this path.</p>
 *
 * <h2>How far a grant reaches</h2>
 *
 * <p>A model's action runs inside a scope, opened by {@link #allowing}. A grant names a path,
 * resolved and normalized against the working directory, and ends with the scope it was given in.
 * Another action and another thread are refused as before. The thread a command is dispatched on
 * is given the scope of the thread that dispatched it, through {@link #carrying}.</p>
 *
 * <ul>
 *   <li>A granted path passes every file rule: traversal, the project boundary, the protected
 *       system locations and the credential rule.</li>
 *   <li>A file beneath a granted directory, such as a file a search of that directory reads,
 *       passes the project boundary and the protected system locations. It still answers to the
 *       credential rule, because the person was shown the directory, not the file.</li>
 *   <li>Sandbox mode still applies, because the person set it.</li>
 * </ul>
 *
 * <p>Thread-safe: each thread has a scope of its own, and a scope reaches another thread only
 * as a copy, through {@link #carrying}.</p>
 */
public final class FileGrants {

    /**
     * The open scope's granted paths; {@code null} when no action is running on this thread.
     *
     * <p>Per-thread context, not shared state: see the class comment on how a scope reaches another
     * thread.</p>
     */
    private static final ThreadLocal<Set<Path>> SCOPE = new ThreadLocal<>();

    private FileGrants() {
    }

    /**
     * Runs {@code work} in a scope with {@code filePath} allowed.
     *
     * @param filePath the path the person allowed, as the action wrote it
     * @param work     the action
     * @param <T>      what the action returns
     * @return what {@code work} returned
     */
    public static <T> T allowing(String filePath, Supplier<T> work) {
        return allowing(java.util.Collections.singletonList(filePath), work);
    }

    /**
     * Runs {@code work} in a scope with every one of {@code filePaths} allowed.
     *
     * <p>The scope holds the grants of any scope around it, and the grants given inside it through
     * {@link #grant}. All of them end when {@code work} returns.</p>
     *
     * @param filePaths the paths the person allowed, as the action wrote them; may be empty
     * @param work      the action
     * @param <T>       what the action returns
     * @return what {@code work} returned
     */
    public static <T> T allowing(Collection<String> filePaths, Supplier<T> work) {
        Set<Path> outer = SCOPE.get();
        Set<Path> scope = outer == null ? new HashSet<>() : new HashSet<>(outer);
        for (String filePath : filePaths) {
            Path path = resolve(filePath);
            if (path != null) {
                scope.add(path);
            }
        }
        SCOPE.set(scope);
        try {
            return work.get();
        } finally {
            restore(outer);
        }
    }

    /**
     * Adds a path to the scope of the action running on this thread.
     *
     * <p>For a command that finds the file itself, and asks the person about it while it runs.</p>
     *
     * @param filePath the path the person allowed
     * @return whether it was granted; {@code false} when no action's scope is open, because a
     *         grant with no scope to end it would outlive the action
     */
    public static boolean grant(String filePath) {
        Set<Path> scope = SCOPE.get();
        Path      path  = resolve(filePath);
        if (scope == null || path == null) {
            return false;
        }
        scope.add(path);
        return true;
    }

    /** @return whether a model's action is running on this thread, so a grant has a scope to end */
    public static boolean isOpen() {
        return SCOPE.get() != null;
    }

    /**
     * Wraps {@code body} so it runs in a copy of the calling thread's scope.
     *
     * <p>A command is dispatched on a thread of its own, so an interrupt has a thread to land on.
     * Without this the person's yes stayed on the thread that asked, and the command that ran on
     * the new thread refused the file it had just been allowed. See
     * {@code ThreadHandover}.</p>
     *
     * @param body the work about to be handed to another thread
     * @return the same work, wrapped; {@code null} for {@code null}
     */
    public static Runnable carrying(Runnable body) {
        Set<Path> scope = SCOPE.get();
        if (body == null || scope == null) {
            return body;
        }
        Set<Path> granted = Set.copyOf(scope);
        return () -> {
            Set<Path> outer = SCOPE.get();
            Set<Path> here  = outer == null ? new HashSet<>() : new HashSet<>(outer);
            here.addAll(granted);
            SCOPE.set(here);
            try {
                body.run();
            } finally {
                restore(outer);
            }
        };
    }

    /**
     * Whether the person allowed a path for the action running on this thread.
     *
     * <p>For a command that keeps a check of its own beside the shared rules, such as {@code read}
     * on a key file, so the person's yes is not refused a second time inside the command.</p>
     *
     * @param filePath a path as written
     * @return whether it is granted
     */
    public static boolean covers(String filePath) {
        return isGranted(resolve(filePath));
    }

    /**
     * @param path a path, resolved and normalized as {@link #resolve} does
     * @return whether the person allowed it for the action running on this thread
     */
    static boolean isGranted(Path path) {
        Set<Path> scope = SCOPE.get();
        return scope != null && path != null && scope.contains(path.toAbsolutePath().normalize());
    }

    /**
     * @param path a path, resolved and normalized as {@link #resolve} does
     * @return whether it lies beneath a directory the person allowed for the action running on
     *         this thread
     */
    static boolean isBeneathGrant(Path path) {
        Set<Path> scope = SCOPE.get();
        if (scope == null || path == null) {
            return false;
        }
        Path normalized = path.toAbsolutePath().normalize();
        for (Path granted : scope) {
            if (!normalized.equals(granted) && normalized.startsWith(granted)
                && Files.isDirectory(granted)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The path a grant for {@code filePath} names.
     *
     * @param filePath a path as written
     * @return the path against the working directory, normalized, or {@code null} when it is not a
     *         path
     */
    public static Path resolve(String filePath) {
        String workingDirectory = System.getProperty("user.dir");
        if (filePath == null || filePath.isBlank() || workingDirectory == null) {
            return null;
        }
        try {
            Path given = Paths.get(filePath);
            Path root  = Paths.get(workingDirectory).toAbsolutePath();
            return (given.isAbsolute() ? given : root.resolve(given)).toAbsolutePath().normalize();
        } catch (InvalidPathException | SecurityException notAPath) {
            return null;
        }
    }

    private static void restore(Set<Path> outer) {
        if (outer == null) {
            SCOPE.remove();
        } else {
            SCOPE.set(outer);
        }
    }
}
