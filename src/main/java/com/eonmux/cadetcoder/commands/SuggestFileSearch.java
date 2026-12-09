package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Finds the file a {@code suggest} run is about.
 *
 * <p>Takes a path as given, offers to search the project when it names no file, and reads the
 * person's choice among the files a search found. The chosen file is handed to the reading step
 * through the continuation it was built with. Not thread-safe: one instance serves one step of one
 * run.</p>
 */
final class SuggestFileSearch {

    /** The most files a search offers to choose from. */
    private static final int SEARCH_LIMIT = 10;

    private final Map<String, Object>          context;
    private final Function<String, StepResult> readChosen;
    /** What a search of the project skips. */
    private final ProjectTreeWalk              treeWalk;

    /**
     * @param context    the run's step context, which records where the dialogue stands
     * @param readChosen continues the run with the chosen file's absolute path
     * @param treeWalk   what a search of the project skips
     */
    SuggestFileSearch(Map<String, Object> context, Function<String, StepResult> readChosen,
                      ProjectTreeWalk treeWalk) {
        this.context    = context;
        this.readChosen = readChosen;
        this.treeWalk   = treeWalk;
    }

    /**
     * Reads the file named on the command line, or asks whether to search when it does not exist.
     *
     * @param filePath the path as given
     * @return the next step's result
     */
    StepResult locate(String filePath) {
        File file = new File(filePath);
        if (!file.exists()) {
            return askToSearch(filePath, "File not found: " + filePath,
                    "The file '" +
                    filePath +
                    "' was not found. Should I search for files matching this pattern?");
        }
        return readChosen.apply(file.getAbsolutePath());
    }

    /**
     * Reads the file named in an answer, or asks whether to search when it does not exist.
     *
     * @param llmResponse the answer naming a file
     * @return the next step's result
     */
    StepResult locateAnswer(String llmResponse) {
        if (llmResponse == null || llmResponse.trim().isEmpty()) {
            return StepResult.failure("No file provided, suggestions cancelled", context);
        }
        String named         = llmResponse.trim();
        File   requestedFile = new File(named);
        if (!requestedFile.exists()) {
            return askToSearch(named, "File not found",
                    "The file '" + named + "' was not found. Should I search for it?");
        }
        return readChosen.apply(requestedFile.getAbsolutePath());
    }

    private StepResult askToSearch(String pattern, String output, String question) {
        context.put("searchPattern", pattern);
        context.put("step", "search_file");
        return StepResult.continuing(output, context, question);
    }

    /**
     * Searches for the file that was not found, when the answer to "Should I search?" agrees.
     *
     * @param llmResponse the answer to that question
     * @return the next step's result
     */
    StepResult searchFile(String llmResponse) {
        if (llmResponse == null
            || !(YesAnswer.in(llmResponse) || llmResponse.trim().toLowerCase().contains("search"))) {
            return StepResult.failure("Suggestions cancelled", context);
        }
        return searchFor((String) context.get("searchPattern"));
    }

    /**
     * Searches the project for files whose names contain the pattern's file name, reading the file
     * at once when there is exactly one and offering a numbered list when there are several.
     */
    private StepResult searchFor(String pattern) {
        // Match against the filename component of the pattern, not the raw
        // pattern: getFileName() returns only the last path component, so a
        // path-like pattern (e.g. "src/main/java/Foo.java") could never match.
        Path   patternPath = Paths.get(pattern);
        String patternName = patternPath.getFileName() != null
                ? patternPath.getFileName().toString()
                : pattern;

        List<Path> matchingFiles;
        try {
            matchingFiles = filesNamedLike(patternName);
        } catch (IOException | UncheckedIOException e) {
            return StepResult.failure("Error searching for files: " + e.getMessage(), context);
        }

        if (matchingFiles.isEmpty()) {
            return StepResult.failure("No files found matching: " + pattern, context);
        }
        if (matchingFiles.size() == 1) {
            return readChosen.apply(matchingFiles.get(0).toString());
        }
        context.put("matchingFiles", matchingFiles);
        context.put("step", "select_file");
        return StepResult.continuing(FileChoice.numbered("Found multiple files:\n", matchingFiles), context,
                "Which file would you like suggestions for? Please specify the number or full path.");
    }

    /**
     * Reads the person's choice from the files a search found.
     *
     * @param llmResponse the answer, or {@code null} when none came
     * @return the next step's result
     */
    StepResult selectFile(String llmResponse) {
        if (llmResponse == null) {
            return StepResult.failure("No file selection provided, suggestions cancelled", context);
        }
        Object matchingFiles = context.get("matchingFiles");
        if (!(matchingFiles instanceof List)) {
            return StepResult.failure("Error: no matching files available for selection", context);
        }

        String         selected = llmResponse.trim();
        Optional<Path> chosen   = FileChoice.pick(FileChoice.pathsIn(matchingFiles), selected);
        if (chosen.isPresent()) {
            return readChosen.apply(chosen.get().toString());
        }
        return StepResult.continuing("Invalid selection: " + selected, context,
                "Please select a valid file number or provide the full path.");
    }

    /**
     * The project files whose names contain the given text, at most {@link #SEARCH_LIMIT} of them.
     *
     * @throws IOException          when the walk cannot start
     * @throws UncheckedIOException when a directory cannot be read during the walk
     */
    private List<Path> filesNamedLike(String patternName) throws IOException {
        Path searchRoot = Paths.get(".").toAbsolutePath();
        try (Stream<Path> stream = Files.walk(searchRoot)) {
            return stream.filter(Files::isRegularFile)
                         .filter(path -> !isExcludedSearchPath(searchRoot, path))
                         .filter(path -> path.getFileName().toString().contains(patternName))
                         .limit(SEARCH_LIMIT)
                         .collect(Collectors.toList());
        }
    }

    /**
     * Whether a candidate lies inside a directory a project walk skips.
     *
     * <p>The rule is {@code ProjectTreeWalk}'s, not this command's, so a bundle in {@code dist/} or
     * a vendored copy in {@code out/} is skipped here exactly as {@code grep} and {@code ls} skip it,
     * and never offered to the model as the user's own code.</p>
     */
    private boolean isExcludedSearchPath(Path root, Path candidate) {
        Path relative = root.relativize(candidate);
        for (int i = 0; i < relative.getNameCount() - 1; i++) {
            if (treeWalk.isPrunedName(relative.getName(i).toString())) {
                return true;
            }
        }
        return false;
    }
}
