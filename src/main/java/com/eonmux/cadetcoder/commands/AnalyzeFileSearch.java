package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.context.FilePathResolver.ResolvedPath;
import com.eonmux.cadetcoder.context.FilePathResolver;
import com.eonmux.cadetcoder.error.FailureReporter;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Function;

/**
 * Finds the file an {@code analyze} run is about when the path it was given names none.
 *
 * <p>Offers the files the resolver or a search turned up, reads the person's choice among them,
 * and hands the chosen file to the reading step through the continuation it was built with. Not
 * thread-safe: one instance serves one step of one run.</p>
 */
final class AnalyzeFileSearch {

    private static final String WHICH_FILE =
            "Which file would you like to analyze? Please specify the number or full path.";

    private static final String SELECT_OR_PROVIDE =
            "Please select a file number or provide a different file path.";

    private final Map<String, Object>          context;
    private final Function<String, StepResult> readChosen;
    /** Finds the file a typed name or pattern means. */
    private final FilePathResolver             resolver;
    /** The reporter of a search that failed outright. */
    private final FailureReporter              failures;

    /**
     * @param context    the run's step context, which records where the dialogue stands
     * @param readChosen continues the run with the chosen file's path
     * @param resolver   finds the file a typed name or pattern means
     * @param failures   the reporter of a search that failed outright
     */
    AnalyzeFileSearch(Map<String, Object> context, Function<String, StepResult> readChosen,
                      FilePathResolver resolver, FailureReporter failures) {
        this.context    = context;
        this.readChosen = readChosen;
        this.resolver   = resolver;
        this.failures   = failures;
    }

    /**
     * Answers a path that was not found, offering the resolver's alternatives when it had any and
     * asking whether to search when it had none.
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
        context.put("step", "select_alternative");
        String alternatives = FileChoice.numbered(
                "File not found: " + filepath + "\nDid you mean one of these?\n", resolved.getAlternatives(), 5);
        return StepResult.continuing(alternatives, context, SELECT_OR_PROVIDE);
    }

    /**
     * Reads the answer to the alternatives offered for a path that was not found: a number picks
     * one of them, and anything else is tried as a new path.
     *
     * @param llmResponse the answer, or {@code null} when none has come yet
     * @return the next step's result
     */
    StepResult selectAlternative(String llmResponse) {
        if (llmResponse == null) {
            return StepResult.continuing("Waiting for file selection", context, SELECT_OR_PROVIDE);
        }
        List<Path>       alternatives = FileChoice.pathsIn(context.get("alternatives"));
        Optional<String> chosen       = alternatives.isEmpty()
                ? Optional.empty()
                : chooseAlternative(alternatives, llmResponse.trim());
        if (chosen.isPresent()) {
            return readChosen.apply(chosen.get());
        }
        return StepResult.continuing("Invalid selection: " + llmResponse, context,
                "Please select a valid file number or provide a different file path.");
    }

    private Optional<String> chooseAlternative(List<Path> alternatives, String selected) {
        OptionalInt number = FileChoice.numberIn(selected);
        if (number.isPresent()) {
            return FileChoice.byNumber(alternatives, number.getAsInt()).map(Path::toString);
        }
        ResolvedPath typed = resolver.resolve(selected, Paths.get("."));
        return typed.exists() ? Optional.of(typed.getPath().toString()) : Optional.empty();
    }

    /**
     * Searches when the answer allows it.
     *
     * <p>Two intents reach the search step. After a path was not found, {@code searchPattern} holds
     * it and the question was a yes/no confirmation, so only a normalized affirmative proceeds --
     * never a loose substring scan that matched negatives like "no, don't search" or "yesterday".
     * With no path given at all, the answer is itself the file name or pattern to use.</p>
     *
     * @param llmResponse the answer to the question that led here
     * @return the next step's result
     */
    StepResult searchFile(String llmResponse) {
        Optional<String> pattern = searchPatternFrom(llmResponse);
        if (pattern.isEmpty()) {
            return StepResult.failure("Analysis cancelled", context);
        }
        return searchFor(pattern.get());
    }

    private Optional<String> searchPatternFrom(String llmResponse) {
        String storedPattern = (String) context.get("searchPattern");
        if (storedPattern != null && !storedPattern.isBlank()) {
            return isAffirmative(llmResponse) ? Optional.of(storedPattern) : Optional.empty();
        }
        if (llmResponse == null || llmResponse.isBlank() || isNegative(llmResponse)) {
            return Optional.empty();
        }
        return Optional.of(llmResponse.trim());
    }

    /**
     * Normalized affirmative check for a yes/no confirmation. Accepts only an exact (trimmed,
     * case-insensitive) {@code y}, {@code yes}, or {@code search}; everything else -- including
     * negatives like "no, don't search" and unrelated text -- is treated as a decline, so a
     * negative that merely contains "yes" or "search" never starts a search.
     */
    static boolean isAffirmative(String response) {
        if (response == null) {
            return false;
        }
        String normalized = response.trim().toLowerCase(Locale.ROOT);
        return normalized.equals("y") || normalized.equals("yes") || normalized.equals("search");
    }

    /**
     * Normalized negative check used on the no-args path, where the response carries a filename
     * rather than a yes/no answer. Only an exact {@code n}/{@code no}/{@code cancel} (or a leading
     * "no," reply) cancels; a bare filename does not.
     */
    static boolean isNegative(String response) {
        if (response == null) {
            return false;
        }
        String normalized = response.trim().toLowerCase(Locale.ROOT);
        return normalized.equals("n") || normalized.equals("no") || normalized.equals("cancel")
               || normalized.startsWith("no,") || normalized.startsWith("no ");
    }

    private StepResult searchFor(String pattern) {
        ResolvedPath searchResult;
        try {
            searchResult = resolver.resolve(pattern, Paths.get("."));
        } catch (InvalidPathException e) {
            failures.handleException(e);
            return StepResult.failure("Error searching for files: " + e.getMessage(), context);
        }
        if (!searchResult.hasAlternatives()) {
            return StepResult.failure("No files found matching: " + pattern, context);
        }

        List<Path> alternatives = searchResult.getAlternatives();
        if (alternatives.size() == 1) {
            return readChosen.apply(alternatives.get(0).toString());
        }
        context.put("matchingFiles", alternatives);
        context.put("step", "select_file");
        return StepResult.continuing(FileChoice.numbered("Found multiple files:\n", alternatives), context,
                WHICH_FILE);
    }

    /**
     * Reads the person's choice from the files a search found.
     *
     * @param llmResponse the answer, or {@code null} when none has come yet
     * @return the next step's result
     */
    StepResult selectFile(String llmResponse) {
        if (llmResponse == null) {
            return StepResult.continuing("Waiting for file selection", context, WHICH_FILE);
        }
        Optional<Path> chosen =
                FileChoice.pick(FileChoice.pathsIn(context.get("matchingFiles")), llmResponse.trim());
        if (chosen.isPresent()) {
            return readChosen.apply(chosen.get().toString());
        }
        return StepResult.continuing("Invalid selection: " + llmResponse, context,
                "Please select a valid file number or provide the full path.");
    }
}
