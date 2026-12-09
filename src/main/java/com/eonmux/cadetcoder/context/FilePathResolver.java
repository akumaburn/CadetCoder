package com.eonmux.cadetcoder.context;

import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.UnifiedOutput;

import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import java.io.IOException;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Resolves a file path, and searches the project for files of a similar name when the path itself
 * does not exist.
 *
 * <p>Immutable, and safe to use from any thread.</p>
 */
public final class FilePathResolver {

    private static final int MAX_SEARCH_DEPTH = 10;

    /** What a search for a similar name skips. */
    private final ProjectTreeWalk treeWalk;

    /** @param treeWalk what a search for a similar name skips */
    public FilePathResolver(ProjectTreeWalk treeWalk) {
        this.treeWalk = treeWalk;
    }

    /** Whether a path may name a file that does not exist yet. */
    private enum Target {
        /** Only a file that exists. */
        EXISTING,
        /** A file that exists, or a new one in a directory that does. */
        EXISTING_OR_NEW
    }

    /**
     * Resolves the path of a file that exists, searching for alternatives if the exact path is not
     * found.
     *
     * @param inputPath The input path (can be absolute, relative, or just a filename)
     * @param baseDir   The base directory to search from (usually the current working directory)
     * @return A ResolvedPath object containing the resolved path and search information
     */
    public ResolvedPath resolve(String inputPath, Path baseDir) {
        return resolve(inputPath, baseDir, Target.EXISTING);
    }

    /**
     * Resolves a path that may name a new file: one in a directory that exists is taken as a file
     * to create, and anything else is searched for as {@link #resolve(String, Path)} does.
     *
     * @param inputPath The input path (can be absolute, relative, or just a filename)
     * @param baseDir   The base directory to search from (usually the current working directory)
     * @return A ResolvedPath object containing the resolved path and search information
     */
    public ResolvedPath resolveAllowingNew(String inputPath, Path baseDir) {
        return resolve(inputPath, baseDir, Target.EXISTING_OR_NEW);
    }

    private ResolvedPath resolve(String inputPath, Path baseDir, Target target) {
        if (inputPath == null || inputPath.trim().isEmpty()) {
            return ResolvedPath.missing(null, "No file path provided");
        }
        Path normalizedPath = normalizePath(inputPath, baseDir);
        if (Files.exists(normalizedPath)) {
            return ResolvedPath.found(normalizedPath);
        }
        if (target == Target.EXISTING_OR_NEW && normalizedPath.getParent() != null
            && Files.exists(normalizedPath.getParent())) {
            return ResolvedPath.toCreate(normalizedPath);
        }
        List<Path> matches = searchForFile(inputPath, baseDir);
        if (matches.isEmpty()) {
            String message = String.format("File not found: %s", inputPath);
            if (target == Target.EXISTING) {
                message += "\nNo similar files found in the project directory.";
            }
            return ResolvedPath.missing(normalizedPath, message);
        }
        if (matches.size() == 1) {
            return onlyMatch(inputPath, matches.get(0));
        }
        return ResolvedPath.ambiguous(normalizedPath, choiceAmong(inputPath, matches), matches);
    }

    /** The one file found in place of the path asked for, announced so the user knows it moved. */
    private static ResolvedPath onlyMatch(String inputPath, Path match) {
        OutputFormatter.printInfo(String.format("File not found at '%s', using: %s", inputPath, match));
        return ResolvedPath.found(match);
    }

    /**
     * Every match, numbered. None is left out: a list cut short leaves the file the user meant
     * unchoosable whenever it falls past the cut.
     */
    private static String choiceAmong(String inputPath, List<Path> matches) {
        StringBuilder message = new StringBuilder();
        message.append(String.format("File not found: %s\n", inputPath));
        message.append("Did you mean one of these?\n");
        for (int i = 0; i < matches.size(); i++) {
            message.append(String.format("  %d. %s\n", i + 1, matches.get(i)));
        }
        return message.toString();
    }

    /**
     * Normalizes a file path, resolving it against the base directory if relative.
     */
    private static Path normalizePath(String filePath, Path baseDir) {
        Path path     = Paths.get(filePath);
        Path absolute = path.isAbsolute() ? path : baseDir.resolve(filePath);
        return absolute.normalize();
    }

    /**
     * Searches for a file in the project directory.
     *
     * <p>The walk itself bounds the depth. A counter kept beside it would have to be decremented on
     * every way out of a directory, and a subtree that is skipped is never handed to
     * {@code postVisitDirectory}, so such a counter only grows.</p>
     *
     * @param searchTerm The file name or partial path to search for
     * @param baseDir    The base directory to search from
     * @return List of matching paths, sorted by relevance
     */
    private List<Path> searchForFile(String searchTerm, Path baseDir) {
        String      fileName = Paths.get(searchTerm).getFileName().toString();
        NameMatches visitor  = new NameMatches(baseDir, fileName, treeWalk);
        try {
            Files.walkFileTree(baseDir, EnumSet.noneOf(FileVisitOption.class), MAX_SEARCH_DEPTH, visitor);
        } catch (IOException e) {
            OutputFormatter.printWarning("Error while searching for files: " + e.getMessage());
        }
        return sortByRelevance(visitor.matches(), searchTerm, baseDir);
    }

    /**
     * Sorts file matches by relevance: exact names first, then files closer to the base directory,
     * then alphabetically.
     */
    private static List<Path> sortByRelevance(List<Path> matches, String searchTerm, Path baseDir) {
        String searchFileName = Paths.get(searchTerm).getFileName().toString().toLowerCase();
        Comparator<Path> exactFirst   = Comparator.comparing(
                path -> !lowerCaseName(path).equals(searchFileName));
        Comparator<Path> shallowFirst = Comparator.comparingInt(
                path -> baseDir.relativize(path).getNameCount());
        return matches.stream()
                      .sorted(exactFirst.thenComparing(shallowFirst).thenComparing(Comparator.naturalOrder()))
                      .collect(Collectors.toList());
    }

    private static String lowerCaseName(Path path) {
        return path.getFileName().toString().toLowerCase();
    }

    /**
     * Collects every file whose name matches the one searched for: exactly, in another case, or in
     * part.
     *
     * <p>Not thread-safe; one instance serves one walk.</p>
     */
    private static final class NameMatches extends SimpleFileVisitor<Path> {
        private final Path            start;
        private final String          fileName;
        private final ProjectTreeWalk treeWalk;
        private final List<Path>      matches = new ArrayList<>();

        NameMatches(Path start, String fileName, ProjectTreeWalk treeWalk) {
            this.start    = start;
            this.fileName = fileName;
            this.treeWalk = treeWalk;
        }

        List<Path> matches() {
            return List.copyOf(matches);
        }

        /** Skips hidden directories and build output, but never the directory the search began in. */
        @Override
        public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
            return treeWalk.isPruned(start, dir) ? FileVisitResult.SKIP_SUBTREE
                                                 : FileVisitResult.CONTINUE;
        }

        @Override
        public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
            if (isMatch(file.getFileName().toString())) {
                matches.add(file);
            }
            return FileVisitResult.CONTINUE;
        }

        /** An unreadable file is passed over rather than ending the search. */
        @Override
        public FileVisitResult visitFileFailed(Path file, IOException exc) {
            return FileVisitResult.CONTINUE;
        }

        /** A directory that could not be listed in full is passed over rather than ending the search. */
        @Override
        public FileVisitResult postVisitDirectory(Path dir, IOException exc) {
            return FileVisitResult.CONTINUE;
        }

        private boolean isMatch(String candidate) {
            return candidate.equals(fileName)
                   || candidate.equalsIgnoreCase(fileName)
                   || candidate.toLowerCase().contains(fileName.toLowerCase());
        }
    }

    /**
     * Result of a path resolution attempt.
     *
     * <p>Immutable.</p>
     */
    public static final class ResolvedPath {
        private static final String SELECTION_PROMPT = "Please select a file (enter number): ";

        /** Whether the resolved path names a file that is there. */
        private enum Presence { EXISTS, ABSENT }

        private final Path       path;
        private final Presence   presence;
        private final String     errorMessage;
        private final List<Path> alternatives;

        private ResolvedPath(Path path, Presence presence, String errorMessage, List<Path> alternatives) {
            this.path         = path;
            this.presence     = presence;
            this.errorMessage = errorMessage;
            this.alternatives = List.copyOf(alternatives);
        }

        /** A path that names an existing file. */
        static ResolvedPath found(Path path) {
            return new ResolvedPath(path, Presence.EXISTS, null, List.of());
        }

        /** A path that does not exist yet, in a directory that does, so it can be created. */
        static ResolvedPath toCreate(Path path) {
            return new ResolvedPath(path, Presence.ABSENT, null, List.of());
        }

        /** A path that does not exist, with nothing to offer in its place. */
        public static ResolvedPath missing(Path path, String errorMessage) {
            return new ResolvedPath(path, Presence.ABSENT, errorMessage, List.of());
        }

        /** A path that does not exist, and the files the user may have meant instead. */
        public static ResolvedPath ambiguous(Path path, String errorMessage, List<Path> alternatives) {
            return new ResolvedPath(path, Presence.ABSENT, errorMessage, alternatives);
        }

        /** @return the resolved path, or {@code null} when no path was given */
        public Path getPath() {
            return path;
        }

        /** @return whether {@link #getPath()} names an existing file */
        public boolean exists() {
            return presence == Presence.EXISTS;
        }

        /** @return what to tell the user when the path cannot be used as given, or {@code null} */
        public String getErrorMessage() {
            return errorMessage;
        }

        /** @return the files offered in place of a missing path, most relevant first; never {@code null} */
        public List<Path> getAlternatives() {
            return alternatives;
        }

        /**
         * Prompts the user to select from alternatives using the TUI-aware
         * {@link com.eonmux.cadetcoder.ui.OutputRouter}.
         *
         * <p>This is the preferred entry point for interactive selection. It works correctly
         * both inside the immediate-mode TUI (where {@code System.in} is owned by JLine and
         * must not be read directly) and in plain CLI mode (where {@code OutputRouter}
         * transparently falls back to {@link System#console()}). The user's response is never
         * echoed to the command history.</p>
         *
         * @return Selected path or {@code null} if no valid selection
         */
        public Path selectFromAlternatives() {
            if (!hasAlternatives()) {
                return null;
            }
            String input = com.eonmux.cadetcoder.ui.OutputRouter.getInstance().getUserInput(SELECTION_PROMPT);
            return parseSelection(input);
        }

        /**
         * Prompts the user to select from alternatives if available, reading from the supplied
         * {@link java.util.Scanner}.
         *
         * <p>Retained for direct/non-TUI callers (and tests). New code should prefer the no-arg
         * {@link #selectFromAlternatives()} which is TUI-aware.</p>
         *
         * @param scanner Scanner to read user input
         * @return Selected path or null if no valid selection
         */
        public Path selectFromAlternatives(java.util.Scanner scanner) {
            if (!hasAlternatives()) {
                return null;
            }
            UnifiedOutput.print(SELECTION_PROMPT);
            return scanner.hasNextLine() ? parseSelection(scanner.nextLine()) : null;
        }

        /**
         * Parses a user-entered selection (1-based index) into the corresponding alternative,
         * returning {@code null} for blank, non-numeric, or out-of-range input.
         */
        private Path parseSelection(String input) {
            if (input == null) {
                return null;
            }
            int selection;
            try {
                selection = Integer.parseInt(input.trim());
            } catch (NumberFormatException notANumber) {
                return null;
            }
            boolean inRange = selection > 0 && selection <= alternatives.size();
            return inRange ? alternatives.get(selection - 1) : null;
        }

        /** @return whether there are files to offer in place of a missing path */
        public boolean hasAlternatives() {
            return !alternatives.isEmpty();
        }
    }
}
