package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.context.FilePathResolver.ResolvedPath;
import com.eonmux.cadetcoder.context.FilePathResolver;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Finds the file an interactive {@code explain} run is about when the path it was given names
 * none.
 *
 * <p>Offers the files the resolver or a search turned up, reads the person's choice among them,
 * and hands the chosen file to the reading step through the continuation it was built with. Not
 * thread-safe: one instance serves one step of one run.</p>
 */
final class ExplainFileSearch {

    private static final String WHICH_FILE =
            "Which file would you like me to explain? Please specify the number or full path.";

    private static final String SELECT_AGAIN =
            "Please select a valid file number or provide the full path.";

    private static final String FOUND_SEVERAL = "Found multiple files:\n";

    private final Map<String, Object>          context;
    private final Function<String, StepResult> readChosen;
    /** Finds the files a pattern names. */
    private final FilePathResolver             resolver;

    /**
     * @param context    the run's step context, which records where the dialogue stands
     * @param readChosen continues the run with the chosen file's path
     * @param resolver   finds the files a pattern names
     */
    ExplainFileSearch(Map<String, Object> context, Function<String, StepResult> readChosen,
                      FilePathResolver resolver) {
        this.context    = context;
        this.readChosen = readChosen;
        this.resolver   = resolver;
    }

    /**
     * Answers a path that was not found, listing up to five of the resolver's alternatives when it
     * had any and asking whether to search when it had none.
     *
     * @param filepath the path as given
     * @param resolved what the resolver made of it
     * @return the question for the person
     */
    StepResult reportMissing(String filepath, ResolvedPath resolved) {
        context.put("searchPattern", filepath);
        context.put("alternatives", resolved.getAlternatives());
        context.put("step", "search_file");

        if (!resolved.hasAlternatives()) {
            return StepResult.continuing("File not found: " + filepath, context,
                    "The file '" +
                    filepath +
                    "' was not found. Should I search for files matching this pattern?");
        }

        List<Path> alternatives = resolved.getAlternatives();
        return offerChoice(alternatives, FileChoice.numbered(
                "File not found: " + filepath + "\nDid you mean one of these?\n", alternatives, 5));
    }

    /**
     * Searches when the answer asks for it. With no path given, the answer itself is the pattern,
     * as it is the only text the person supplied.
     *
     * @param llmResponse the answer to the question that led here
     * @return the next step's result
     */
    StepResult searchFile(String llmResponse) {
        if (!asksToSearch(llmResponse)) {
            return StepResult.failure("Explanation cancelled", context);
        }
        String storedPattern = (String) context.get("searchPattern");
        String pattern       = storedPattern == null || storedPattern.isBlank()
                ? llmResponse.trim()
                : storedPattern;
        return searchFor(pattern);
    }

    private static boolean asksToSearch(String llmResponse) {
        return llmResponse != null
               && (llmResponse.toLowerCase().contains("yes") || llmResponse.toLowerCase().contains("search"));
    }

    /**
     * Searches the project for a pattern, reading the file at once when the search settles on one
     * and offering a numbered list when it found several.
     */
    private StepResult searchFor(String pattern) {
        ResolvedPath searchResult;
        try {
            searchResult = resolver.resolve(pattern, Paths.get("."));
        } catch (InvalidPathException e) {
            return StepResult.failure("Error searching for files: " + e.getMessage(), context);
        }

        if (searchResult.exists()) {
            // Resolver collapsed a single match to an exact path; use it directly.
            return readChosen.apply(searchResult.getPath().toString());
        }
        if (!searchResult.hasAlternatives()) {
            return StepResult.failure("No files found matching: " + pattern, context);
        }

        List<Path> matchingFiles = searchResult.getAlternatives();
        if (matchingFiles.size() == 1) {
            return readChosen.apply(matchingFiles.get(0).toString());
        }
        return offerChoice(matchingFiles, FileChoice.numbered(FOUND_SEVERAL, matchingFiles));
    }

    /**
     * Reads the person's choice from the files offered, listing them again while no answer has
     * come.
     *
     * @param llmResponse the answer, or {@code null} when none has come yet
     * @return the next step's result
     */
    StepResult selectFile(String llmResponse) {
        List<Path> matchingFiles = FileChoice.pathsIn(context.get("matchingFiles"));
        if (llmResponse == null) {
            return StepResult.continuing(FileChoice.numbered(FOUND_SEVERAL, matchingFiles), context, SELECT_AGAIN);
        }

        String         selected = llmResponse.trim();
        Optional<Path> chosen   = FileChoice.pick(matchingFiles, selected);
        if (chosen.isPresent()) {
            return readChosen.apply(chosen.get().toString());
        }
        return StepResult.continuing("Invalid selection: " + selected, context, SELECT_AGAIN);
    }

    private StepResult offerChoice(List<Path> candidates, String listing) {
        context.put("matchingFiles", candidates);
        context.put("step", "select_file");
        return StepResult.continuing(listing, context, WHICH_FILE);
    }
}
