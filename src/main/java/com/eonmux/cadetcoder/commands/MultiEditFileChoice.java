package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.security.WritePathPolicy;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The steps of {@code multiedit} that settle which file is edited: the one named, one found by
 * searching for the name, or one picked from what the search found.
 *
 * <p>Not thread-safe: it belongs to one {@link MultiEditCommand} and runs on the thread driving
 * that command's run.</p>
 */
final class MultiEditFileChoice {

    /** Maximum directory depth to traverse when searching for a file by pattern. */
    private static final int FILE_SEARCH_MAX_DEPTH = 10;

    /** Most files a search offers to pick from. */
    private static final int MOST_FILES_OFFERED = 10;

    private static final String WHAT_EDITS = "What edits would you like to make to this file?";

    private final MultiEditCommand owner;

    /**
     * @param owner the command whose steps these are, which takes the next step
     */
    MultiEditFileChoice(MultiEditCommand owner) {
        this.owner = owner;
    }

    /**
     * The path the write policy allows {@code multiedit} to change, normalised so later steps work
     * on a path with no {@code ..} segments left in it.
     *
     * @param filePath the path as given
     * @param files    decides whether the file may be written, asking the person when it is held
     * @return the normalised path, or empty when it may not be written; the reason is printed
     */
    static Optional<Path> writable(Path filePath, FileQuestion files) {
        try {
            WritePathPolicy.Decision decision = files.decideWrite("multiedit", filePath);
            if (!decision.isAllowed()) {
                OutputFormatter.printError(WritePathPolicy.reasonFor(decision, filePath));
                return Optional.empty();
            }
            return Optional.of(WritePathPolicy.normalize(filePath,
                    Paths.get(System.getProperty("user.dir")).toAbsolutePath()));
        } catch (InvalidPathException e) {
            OutputFormatter.printError("Invalid file path: " + filePath);
            return Optional.empty();
        }
    }

    /**
     * The {@code initial} step: takes the file the arguments name.
     *
     * @param args    the command's arguments, the file first
     * @param context the run's context
     * @return the next step's result
     */
    StepResult takeArguments(String[] args, Map<String, Object> context) {
        if (args.length < 1) {
            context.put("step", "get_file");
            return StepResult.continuing("No file specified", context,
                    "Which file would you like to edit? Please provide the file path.");
        }
        String filePathArg = args[0];
        // Resolved and checked against the shared policy before the filesystem is touched, so the
        // existence check honours it too (credential denylist, dangerous paths, containment).
        Optional<Path> validatedPath = writable(Paths.get(filePathArg), owner.files());
        if (validatedPath.isEmpty()) {
            return StepResult.failure("Error: Access denied for file path: " + filePathArg, context);
        }
        context.put("args", args);
        if (!Files.exists(validatedPath.get())) {
            context.put("searchPattern", filePathArg);
            context.put("step", "search_file");
            return StepResult.continuing("File not found: " + filePathArg, context,
                    "The file '" + filePathArg + "' was not found. Should I search for files matching this pattern?");
        }
        return chosen(validatedPath.get(), "File selected: ", context);
    }

    /**
     * The {@code get_file} step: takes the file named in answer to which file to edit.
     *
     * @param context     the run's context
     * @param llmResponse the answer
     * @return the next step's result
     */
    StepResult takeNamedFile(Map<String, Object> context, String llmResponse) {
        if (llmResponse == null || llmResponse.trim().isEmpty()) {
            return StepResult.failure("No file provided, multiedit cancelled", context);
        }
        String named         = llmResponse.trim();
        Path   requestedFile = ProjectFile.at(named);
        if (!Files.exists(requestedFile)) {
            context.put("searchPattern", named);
            context.put("args", new String[] {named});
            context.put("step", "search_file");
            return StepResult.continuing("File not found", context,
                    "The file '" + named + "' was not found. Should I search for it?");
        }
        context.put("filePath", requestedFile.toString());
        context.put("args", new String[] {requestedFile.toString()});
        context.put("step", "get_edit_request");
        return StepResult.continuing("File found: " + requestedFile.getFileName(), context, WHAT_EDITS);
    }

    /**
     * The {@code search_file} step: searches for files whose name holds the pattern, when the
     * answer agrees to a search.
     *
     * @param context     the run's context, holding the pattern
     * @param llmResponse the answer to whether to search
     * @return the file found, the files to pick from, or why there are none
     */
    StepResult search(Map<String, Object> context, String llmResponse) {
        if (llmResponse == null
            || !(llmResponse.toLowerCase().contains("yes") || llmResponse.toLowerCase().contains("search"))) {
            return StepResult.failure("Multiedit cancelled", context);
        }
        String     pattern = (String) context.get("searchPattern");
        List<Path> matchingFiles;
        try {
            matchingFiles = filesNamedLike(pattern);
        } catch (IOException | UncheckedIOException e) {
            return StepResult.failure("Error searching for files: " + e.getMessage(), context);
        }
        if (matchingFiles.isEmpty()) {
            return StepResult.failure("No files found matching: " + pattern, context);
        }
        if (matchingFiles.size() == 1) {
            return chosen(matchingFiles.get(0), "File found: ", context);
        }
        return offered(matchingFiles, context);
    }

    /**
     * The regular files under the working directory whose name holds {@code pattern}.
     *
     * <p>Closed: {@code Files.walk} holds an open directory stream per level, and this runs on a
     * user-driven path that can be taken many times in one session.</p>
     */
    private static List<Path> filesNamedLike(String pattern) throws IOException {
        Path currentDir = Paths.get(".").toAbsolutePath();
        try (Stream<Path> walk = Files.walk(currentDir, FILE_SEARCH_MAX_DEPTH)) {
            return walk.filter(Files::isRegularFile)
                       .filter(path -> path.getFileName().toString().contains(pattern))
                       .limit(MOST_FILES_OFFERED)
                       .collect(Collectors.toList());
        }
    }

    /** Lists the files a search found and asks which one to edit. */
    private static StepResult offered(List<Path> matchingFiles, Map<String, Object> context) {
        StringBuilder fileList = new StringBuilder("Found multiple files:\n");
        for (int i = 0; i < matchingFiles.size(); i++) {
            fileList.append(i + 1).append(". ").append(matchingFiles.get(i)).append("\n");
        }
        context.put("matchingFiles", matchingFiles);
        context.put("step", "select_file");
        return StepResult.continuing(fileList.toString(), context,
                "Which file would you like to edit? Please specify the number or full path.");
    }

    /**
     * The {@code select_file} step: takes the file picked from those a search found, by its number
     * or by its path.
     *
     * @param context     the run's context, holding the files offered
     * @param llmResponse the answer
     * @return the next step's result
     */
    StepResult takeSelection(Map<String, Object> context, String llmResponse) {
        if (llmResponse == null) {
            // No selection: a clear failure rather than the misleading "Unknown step".
            return StepResult.failure("No selection provided, multiedit cancelled", context);
        }
        if (!(context.get("matchingFiles") instanceof List<?> offered)) {
            return StepResult.failure("Error: No matching files available for selection", context);
        }
        List<Path>     matchingFiles = pathsIn(offered);
        String         selected      = llmResponse.trim();
        Optional<Path> picked        = picked(matchingFiles, selected);
        if (picked.isPresent()) {
            return chosen(picked.get(), "File selected: ", context);
        }
        return StepResult.continuing("Invalid selection: " + selected, context,
                "Please select a valid file number or provide the full path.");
    }

    /**
     * The file an answer picks: by its number when the answer is a number, else by its path.
     *
     * @param matchingFiles the files offered, numbered from one
     * @param selected      the answer, trimmed
     * @return the file, or empty when the answer picks none
     */
    private static Optional<Path> picked(List<Path> matchingFiles, String selected) {
        OptionalInt number = numberIn(selected);
        if (number.isPresent()) {
            int index = number.getAsInt() - 1;
            return index >= 0 && index < matchingFiles.size()
                   ? Optional.of(matchingFiles.get(index))
                   : Optional.empty();
        }
        return matchingFiles.stream()
                            .filter(path -> path.toString().equals(selected)
                                            || path.toString().endsWith(selected))
                            .findFirst();
    }

    private static OptionalInt numberIn(String answer) {
        try {
            return OptionalInt.of(Integer.parseInt(answer));
        } catch (NumberFormatException notANumber) {
            return OptionalInt.empty();
        }
    }

    private static List<Path> pathsIn(List<?> held) {
        List<Path> paths = new ArrayList<>();
        for (Object element : held) {
            if (element instanceof Path path) {
                paths.add(path);
            }
        }
        return paths;
    }

    /**
     * Takes a file as the one to edit, and asks for the edits unless the arguments carry them.
     *
     * @param file    the file
     * @param said    what to say before its name
     * @param context the run's context, holding the original arguments
     * @return the next step's result
     */
    private StepResult chosen(Path file, String said, Map<String, Object> context) {
        context.put("filePath", file.toString());
        String[] originalArgs = (String[]) context.get("args");
        if (originalArgs.length < 2) {
            context.put("step", "get_edit_request");
            return StepResult.continuing(said + file.getFileName(), context, WHAT_EDITS);
        }
        return owner.continueAt("prepare_edits", originalArgs, context);
    }
}
