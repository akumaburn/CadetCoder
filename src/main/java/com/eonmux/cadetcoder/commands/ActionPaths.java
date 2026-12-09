package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.parsing.AIAction;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.FailureReason;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;

/**
 * Repairing the paths a model names in an action.
 *
 * <h2>The two halves</h2>
 *
 * <p>Every action that touches a file teaches this conversation where a file really is, and every
 * action that names a file it has not seen may need telling. So each dispatched action is read for
 * paths worth remembering, and each proposed action is read for paths that are plainly stand-ins and
 * substituted from what was remembered.</p>
 *
 * <h2>Why this is not the same rule as {@code util.PlaceholderPath}</h2>
 *
 * <p>That one serves a command, which may be typed by a person: its shapes are the few no project
 * path has, and its answer is whatever the project tree holds. This one reads only a model's
 * action before it is dispatched, so it also takes the vaguer shapes a model writes when it is
 * describing a project rather than naming this one ({@code your/project/}, {@code /sample/}), and
 * its answer comes first from what this conversation has already seen. Widening the command's rule
 * to these shapes would redirect paths a person typed on purpose.</p>
 *
 * <p>Not thread-safe: it belongs to one conversation, whose actions run one at a time.</p>
 */
final class ActionPaths {

    private final LoggingCommandSupport log;
    private final ProjectFileSearch     search;
    private final FilenameSimilarity    names;

    /**
     * @param log      where to record what was substituted, tracked, or could not be found
     * @param treeWalk what a search of the project for a misplaced file skips
     * @param found    what earlier searches of the run found, which this one adds to
     */
    ActionPaths(LoggingCommandSupport log, ProjectTreeWalk treeWalk, FileSearchMemory found) {
        this.log    = log;
        this.search = new ProjectFileSearch(log, treeWalk, found);
        this.names  = new FilenameSimilarity(log);
    }

    /** The one command whose path argument is a LIST of paths rather than a single one. */
    private static final String TAKES_A_LIST_OF_PATHS = "multiread";

    /**
     * Replaces stand-in paths in an action's arguments with real ones.
     *
     * <h2>Why only the path argument</h2>
     *
     * <p>"Looks like a stand-in path" is a question worth asking only of something that is supposed
     * to BE a path. {@code grep}'s first argument is a search pattern and {@code bash}'s is an entire
     * command line: rewriting either changes what runs -- {@code bash "ls src/main/java/com/example/"}
     * would become {@code bash "example"} -- and for a shell command it would change the command
     * after the shell policy had screened it, which {@link ActionShellScreen} deliberately refuses
     * to do.</p>
     *
     * <p>{@link PathArgument} is the table that already answers which argument is a path, and it is
     * what the path checks in {@code ActionRun} consult; asking it here is what keeps the argument
     * that gets repaired and the argument that gets checked the same argument.</p>
     *
     * @param action  the action about to run
     * @param context the conversation, which knows what has been found so far
     * @return a copy of the action with its stand-in paths replaced
     */
    AIAction substituteFoundPaths(AIAction action, ChatContext context) {
        int first = PathArgument.indexFor(action.command(), log);
        if (first == PathArgument.NONE) {
            return action;
        }
        String[] arguments = action.arguments();
        int      last      = TAKES_A_LIST_OF_PATHS.equals(action.command())
                             ? arguments.length - 1
                             : first;

        Map<String, String> foundFiles = context.getFoundFiles();
        for (int i = first; i <= last && i < arguments.length; i++) {
            arguments[i] = repaired(arguments[i], foundFiles);
        }
        return action.withArguments(arguments);
    }

    /**
     * One argument repaired, if it is a stand-in and something better is known.
     *
     * @param argument   the argument to look at; may be {@code null}
     * @param foundFiles what this conversation has found so far
     * @return the replacement, or {@code argument} itself
     */
    private String repaired(String argument, Map<String, String> foundFiles) {
        // An option among a list of paths is not one of the paths.
        if (argument == null || argument.startsWith("-") || !looksLikeAStandIn(argument)) {
            return argument;
        }
        String replacement = bestReplacementFor(argument, foundFiles);
        if (replacement == null || replacement.equals(argument)) {
            return argument;
        }
        OutputFormatter.printInfo("Substituting '" + argument + "' with '" + replacement + "'");
        return replacement;
    }

    /**
     * Remembers the files an action just proved exist, so a later action can be pointed at them.
     *
     * <p>Whatever stops the tracking -- a directory that cannot be read, a path the file system
     * cannot represent, an argument the model left empty -- is only logged, because tracking is an
     * optimisation: a command that ran must not be reported as failed because its bookkeeping
     * did.</p>
     *
     * @param action  the action that ran
     * @param context the conversation to record them in
     */
    void trackFoundFiles(AIAction action, ChatContext context) {
        String[] arguments = action.arguments();
        if (arguments.length == 0) {
            return;
        }
        try {
            track(action.command(), arguments, context);
        } catch (IOException | RuntimeException e) {
            log.logWarning("File Tracking", "Error tracking files: " + FailureReason.of(e));
        }
    }

    /** Records the files one command's arguments prove exist, by what the command does. */
    private void track(String command, String[] arguments, ChatContext context)
            throws IOException {
        switch (command) {
            case "glob" -> trackGlobMatch(arguments[0], context);
            case "read" -> trackIfPresent(arguments[0], context, "read");
            // The pattern is first; the file, when there is one, is second.
            case "grep", "find" -> {
                if (arguments.length >= 2) {
                    trackIfPresent(arguments[1], context, "grep/find");
                }
            }
            case "ls" -> trackDirectoryContents(arguments[0], context);
            // Named rather than checked: the file is about to exist even if it does not yet.
            case "edit", "write" -> trackByName(arguments[0], context);
            default -> {
                // Nothing this command does proves where a file is.
            }
        }
    }

    /** The file a glob pattern is looking for, if the project has one by that name. */
    private void trackGlobMatch(String pattern, ChatContext context) {
        String fileName = pattern.replaceAll("\\*\\*/", "").replaceAll("\\*", "");
        if (fileName.isEmpty()) {
            return;
        }
        String actualPath = search.locate(fileName);
        if (actualPath != null) {
            context.rememberFoundFile(fileName, actualPath);
            log.logDebug("File Tracking", "Tracked file from glob: " + fileName + " -> " + actualPath);
        }
    }

    /** A path an action named, recorded only once it is known to be there. */
    private void trackIfPresent(String filePath, ChatContext context, String from) {
        String fileName = names.baseFilename(filePath);
        if (fileName == null || fileName.isEmpty()) {
            return;
        }
        if (Files.exists(Paths.get(filePath))) {
            context.rememberFoundFile(fileName, filePath);
            log.logDebug("File Tracking",
                    "Tracked file from " + from + ": " + fileName + " -> " + filePath);
        }
    }

    /** A path an action is about to write, recorded whether or not it exists yet. */
    private void trackByName(String filePath, ChatContext context) {
        String fileName = names.baseFilename(filePath);
        if (fileName != null && !fileName.isEmpty()) {
            context.rememberFoundFile(fileName, filePath);
            log.logDebug("File Tracking",
                    "Tracked file from edit/write: " + fileName + " -> " + filePath);
        }
    }

    /** Everything a listed directory holds, since the listing proved all of it exists. */
    private void trackDirectoryContents(String dirPath, ChatContext context)
            throws IOException {
        Path directory = Paths.get(dirPath == null || dirPath.isEmpty() ? "." : dirPath);
        if (!Files.isDirectory(directory)) {
            return;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(directory)) {
            for (Path entry : stream) {
                if (Files.isRegularFile(entry)) {
                    String fileName = entry.getFileName().toString();
                    context.rememberFoundFile(fileName, entry.toString());
                    log.logDebug("File Tracking",
                            "Tracked file from ls: " + fileName + " -> " + entry);
                }
            }
        }
    }

    /**
     * Whether a path is a stand-in rather than somewhere real.
     *
     * <p>These are the shapes a model produces when it is describing where a file would be rather
     * than saying where this one is: an example package, a {@code path/to/} lead-in, the word
     * placeholder, or a bare filename with no directory at all.</p>
     *
     * @param path the argument to judge
     * @return {@code true} when it should be replaced if a replacement can be found
     */
    boolean looksLikeAStandIn(String path) {
        if (path == null || path.isEmpty()) {
            return false;
        }
        return path.contains("/example/")
               || path.startsWith("path/to/")
               || path.contains("/path/to/")
               || path.startsWith("src/main/java/com/example/")
               || path.startsWith("found_path/")
               || (path.contains("found_path") && path.endsWith(".java"))
               || path.contains("placeholder")
               || path.contains("example.")
               // A filename with an extension and no directory: the model knows the name, not where.
               || (path.contains(".java") && !path.contains("/") && !path.contains("\\"))
               || path.contains("your/project/")
               || path.contains("/your/")
               || path.startsWith("project/")
               || path.contains("/project/")
               || path.contains("/sample/")
               || path.contains("/demo/");
    }

    /**
     * The most likely real path for a stand-in.
     *
     * <p>Ordered by how much is known: a path that turns out to exist is kept, then a
     * case-insensitive match for it, then what this conversation has already found, and only then a
     * guess from the project's shape.</p>
     *
     * @param placeholder what the model asked for
     * @param foundFiles  what has been found in this conversation so far
     * @return the replacement, or {@code placeholder} itself when nothing better is known
     */
    String bestReplacementFor(String placeholder, Map<String, String> foundFiles) {
        if (placeholder == null || placeholder.isEmpty()) {
            log.logWarning("Path Replacement", "Empty placeholder path provided");
            return null;
        }
        try {
            Path asked = Paths.get(placeholder);
            if (asked.getFileName() == null) {
                // A root names no file, so nothing found by name can stand in for it.
                log.logWarning("Path Replacement", "Could not find replacement for: " + placeholder);
                return placeholder;
            }
            return replacementFor(placeholder, asked, foundFiles);
        } catch (InvalidPathException e) {
            log.logWarning("Path Replacement",
                    "Error finding replacement for " + placeholder + ": " + e.getMessage());
            return placeholder;
        }
    }

    /** {@link #bestReplacementFor}, once the stand-in is known to be a path that names a file. */
    private String replacementFor(String placeholder, Path asked, Map<String, String> foundFiles) {
        String fileName = asked.getFileName().toString();
        log.logDebug("Path Replacement",
                "Looking for replacement for: " + placeholder + " (filename: " + fileName + ")");
        if (Files.exists(asked)) {
            log.logDebug("Path Replacement",
                    "Path already exists, no replacement needed: " + placeholder);
            return placeholder;
        }
        String sameButForCase = matchIgnoringCase(asked);
        if (sameButForCase != null) {
            log.logDebug("Path Replacement", "Found case-insensitive match: " + sameButForCase);
            return sameButForCase;
        }
        String tracked = fromTrackedFiles(fileName, foundFiles);
        if (tracked != null) {
            return tracked;
        }
        String guessed = search.likelyPath(fileName);
        if (guessed != null) {
            log.logDebug("Path Replacement", "Found heuristic path: " + guessed);
            return guessed;
        }
        log.logWarning("Path Replacement", "Could not find replacement for: " + placeholder);
        return placeholder;
    }

    /**
     * The same path with the casing the filesystem actually uses.
     *
     * <p>Walked one segment at a time from the root of an absolute path, or from the working
     * directory for a relative one, because a case-insensitive comparison of the whole string
     * cannot tell which segment was wrong. The answer is written the way the question was: absolute
     * for an absolute path, relative for a relative one.</p>
     *
     * @return the real path, or {@code null} when any segment has no match
     */
    private static String matchIgnoringCase(Path asked) {
        Path normal = asked.normalize();
        Path found  = normal.getRoot() != null ? normal.getRoot() : Paths.get("");
        for (Path segment : normal) {
            String name  = segment.toString();
            Path   match = "..".equals(name) ? found.resolve(name) : childNamed(found, name);
            if (match == null) {
                return null;
            }
            found = match;
        }
        return found.getNameCount() == 0 || found.toString().isEmpty() ? null : found.toString();
    }

    /**
     * The entry of {@code directory} named {@code segment}, exactly if it has one, else but for its
     * case.
     */
    private static Path childNamed(Path directory, String segment) {
        Path exact = directory.resolve(segment);
        if (Files.exists(exact)) {
            return exact;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(directory)) {
            for (Path entry : stream) {
                if (entry.getFileName().toString().equalsIgnoreCase(segment)) {
                    return entry;
                }
            }
        } catch (IOException | DirectoryIteratorException e) {
            return null;
        }
        return null;
    }

    /** What this conversation has already found, by exact name, then by tail, then by likeness. */
    private String fromTrackedFiles(String fileName, Map<String, String> foundFiles) {
        if (foundFiles == null || foundFiles.isEmpty()) {
            return null;
        }
        for (Map.Entry<String, String> entry : foundFiles.entrySet()) {
            if (entry.getKey().equals(fileName)) {
                log.logDebug("Path Replacement", "Found exact match in tracked files: " + entry.getValue());
                return entry.getValue();
            }
        }
        for (Map.Entry<String, String> entry : foundFiles.entrySet()) {
            if (entry.getValue().endsWith(fileName)) {
                log.logDebug("Path Replacement", "Found path ending match in tracked files: " + entry.getValue());
                return entry.getValue();
            }
        }
        for (Map.Entry<String, String> entry : foundFiles.entrySet()) {
            if (names.areSimilar(entry.getKey(), fileName)) {
                log.logDebug("Path Replacement", "Found similar filename match in tracked files: " + entry.getValue());
                return entry.getValue();
            }
        }
        return null;
    }
}
