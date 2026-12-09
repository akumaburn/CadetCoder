package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * The part of the {@code refactor} dialogue that settles which file to refactor: the path given,
 * the one the person names when none was given, a search when the name matches nothing, and the
 * choice among several matches.
 *
 * <p>Each method is one step of the dialogue. A step that has settled the file and has the
 * instructions already sets the context's next step and calls {@code proceed}, which runs it at
 * once. Holds nothing that changes.</p>
 */
final class RefactorFileChoice {

    private static final String RETRY_HINT = "Re-run 'refactor' with an exact, existing file path to retry.";

    private static final String INSTRUCTIONS_PROMPT = "What refactoring would you like me to perform on this file?";

    /** How deep below the working directory a search looks. */
    private static final int MAX_SEARCH_DEPTH = 5;

    /** How many matches a search collects before it stops. */
    private static final int MAX_MATCHES = 10;

    /** What a search for the file skips. */
    private final ProjectTreeWalk treeWalk;

    /** @param treeWalk what a search for the file skips */
    RefactorFileChoice(ProjectTreeWalk treeWalk) {
        this.treeWalk = treeWalk;
    }

    /**
     * The first step: takes the path and instructions the command was given.
     *
     * @param args    the command's arguments: the path, then the instructions
     * @param context the dialogue's context
     * @param proceed runs the next step once this one has set it
     * @return the step's result
     */
    StepResult start(String[] args, Map<String, Object> context, Supplier<StepResult> proceed) {
        if (args == null || args.length < 1) {
            context.put("step", "get_file");
            return StepResult.continuing("No file specified for refactoring", context,
                    "Which file would you like me to refactor? Please provide the file path.");
        }

        String filePath = args[0];
        File   file     = new File(filePath);
        if (!file.exists()) {
            context.put("searchPattern", filePath);
            context.put("step", "search_file");
            return StepResult.continuing("File not found: " + filePath, context,
                    "The file '" +
                    filePath +
                    "' was not found. Should I search for files matching this pattern?");
        }

        context.put("filePath", file.getAbsolutePath());
        context.put("refactorInstructions",
                args.length > 1 ? Arrays.copyOfRange(args, 1, args.length) : new String[0]);
        context.put("step", "read_file");
        return proceed.get();
    }

    /**
     * Takes the path the person named after being asked for one.
     *
     * @param answer  what the person answered
     * @param context the dialogue's context
     * @return the step's result
     */
    StepResult fromAnswer(String answer, Map<String, Object> context) {
        if (answer == null || answer.trim().isEmpty()) {
            return StepResult.failure("No file provided, refactoring cancelled. " + RETRY_HINT, context);
        }
        String named        = answer.trim();
        File   responseFile = new File(named);
        if (!responseFile.exists()) {
            context.put("searchPattern", named);
            context.put("step", "search_file");
            return StepResult.continuing("File not found", context,
                    "The file '" + named + "' was not found. Should I search for it?");
        }
        context.put("filePath", responseFile.getAbsolutePath());
        context.put("refactorInstructions", new String[0]);
        context.put("step", "get_instructions");
        return StepResult.continuing("File found: " + responseFile.getName(), context, INSTRUCTIONS_PROMPT);
    }

    /**
     * Searches for the name that matched nothing, when the person agreed to a search.
     *
     * @param answer  the person's answer to whether to search
     * @param context the dialogue's context, holding the name to search for
     * @param proceed runs the next step once this one has set it
     * @return the step's result
     */
    StepResult search(String answer, Map<String, Object> context, Supplier<StepResult> proceed) {
        if (!agreesToSearch(answer)) {
            return StepResult.failure(
                    "File not found and search declined for: " + context.get("searchPattern") +
                    ". " + RETRY_HINT,
                    context);
        }
        String     pattern = (String) context.get("searchPattern");
        List<File> matchingFiles;
        try {
            matchingFiles = searchForFiles(pattern);
        } catch (SecurityException e) {
            return StepResult.failure("Error searching for files: " + e.getMessage(), context);
        }

        if (matchingFiles.isEmpty()) {
            return StepResult.failure("No files found matching: " + pattern + ". " + RETRY_HINT, context);
        }
        if (matchingFiles.size() == 1) {
            return choose(matchingFiles.get(0), "File found: ", context, proceed);
        }
        return offerChoice(matchingFiles, context);
    }

    /** A loose reading kept from the start: any answer mentioning "yes" or "search" agrees. */
    private static boolean agreesToSearch(String answer) {
        return answer != null
               && (answer.toLowerCase().contains("yes") || answer.toLowerCase().contains("search"));
    }

    private static StepResult offerChoice(List<File> matchingFiles, Map<String, Object> context) {
        StringBuilder fileList = new StringBuilder("Found multiple files:\n");
        for (int i = 0; i < matchingFiles.size(); i++) {
            fileList.append(i + 1).append(". ").append(matchingFiles.get(i).getPath()).append("\n");
        }
        context.put("matchingFiles", matchingFiles);
        context.put("step", "select_file");
        return StepResult.continuing(fileList.toString(), context,
                "Which file would you like to refactor? Please specify the number or full path.");
    }

    /**
     * Takes the person's choice among the matches a search found, by number or by path.
     *
     * @param answer  the number or path the person gave
     * @param context the dialogue's context, holding the matches
     * @param proceed runs the next step once this one has set it
     * @return the step's result
     */
    StepResult select(String answer, Map<String, Object> context, Supplier<StepResult> proceed) {
        if (answer == null) {
            return StepResult.failure("No file selection provided, refactoring cancelled. " + RETRY_HINT, context);
        }
        Object stored = context.get("matchingFiles");
        if (stored == null) {
            return StepResult.success("No matching files in context", context);
        }
        String         selected = answer.trim();
        Optional<File> chosen   = pick((List<?>) stored, selected);
        if (chosen.isPresent()) {
            return choose(chosen.get(), "File selected: ", context, proceed);
        }
        return StepResult.continuing("Invalid selection: " + selected, context,
                "Please select a valid file number or provide the full path.");
    }

    /**
     * The match a selection names: a 1-based number, or else the path or its ending. A number out
     * of range names nothing.
     */
    private static Optional<File> pick(List<?> matchingFiles, String selected) {
        try {
            int index = Integer.parseInt(selected) - 1;
            return index >= 0 && index < matchingFiles.size()
                    ? Optional.of((File) matchingFiles.get(index))
                    : Optional.empty();
        } catch (NumberFormatException notANumber) {
            return matchingFiles.stream()
                                .map(File.class::cast)
                                .filter(file -> file.getPath().equals(selected) || file.getPath().endsWith(selected))
                                .findFirst();
        }
    }

    /**
     * Settles on a file. With instructions already given the refactoring proceeds; without them the
     * person is asked what to do with it.
     */
    private static StepResult choose(File file, String label, Map<String, Object> context,
                                     Supplier<StepResult> proceed) {
        context.put("filePath", file.getAbsolutePath());
        String[] instructions = (String[]) context.get("refactorInstructions");
        if (instructions == null || instructions.length == 0) {
            context.put("step", "get_instructions");
            return StepResult.continuing(label + file.getName(), context, INSTRUCTIONS_PROMPT);
        }
        context.put("step", "read_file");
        return proceed.get();
    }

    private List<File> searchForFiles(String pattern) {
        List<File> results = new ArrayList<>();
        searchFilesRecursive(new File("."), pattern.toLowerCase(), results, 0);
        return results;
    }

    private void searchFilesRecursive(File dir, String pattern, List<File> results, int depth) {
        if (depth > MAX_SEARCH_DEPTH || results.size() >= MAX_MATCHES) {
            return;
        }
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            if (file.getName().toLowerCase().contains(pattern)) {
                results.add(file);
            }
            if (file.isDirectory() && !treeWalk.isPrunedName(file.getName())) {
                searchFilesRecursive(file, pattern, results, depth + 1);
            }
        }
    }
}
