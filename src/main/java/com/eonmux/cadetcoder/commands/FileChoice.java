package com.eonmux.cadetcoder.commands;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * The file a person picks from a numbered list of candidates.
 *
 * <p>When a file-reading command finds several files for what it was given, it lists them as
 * {@code 1. path} lines and reads the answer back either as a number or as a path. The list and
 * the reading of the answer are one rule, kept here so every command offering such a list reads the
 * answer the same way.</p>
 *
 * <p>Stateless, and therefore safe to use from any thread.</p>
 */
final class FileChoice {

    private FileChoice() {
    }

    /**
     * Renders the candidates as a numbered list under a heading.
     *
     * @param heading    the text before the list, including its own line break
     * @param candidates the files to list
     * @return the heading followed by one {@code n. path} line per candidate
     */
    static String numbered(String heading, List<Path> candidates) {
        return numbered(heading, candidates, candidates.size());
    }

    /**
     * Renders at most {@code limit} candidates as a numbered list under a heading.
     *
     * @param heading    the text before the list, including its own line break
     * @param candidates the files to list
     * @param limit      how many candidates to list at most
     * @return the heading followed by one {@code n. path} line per listed candidate
     */
    static String numbered(String heading, List<Path> candidates, int limit) {
        StringBuilder list  = new StringBuilder(heading);
        int           shown = Math.min(limit, candidates.size());
        for (int i = 0; i < shown; i++) {
            list.append(i + 1).append(". ").append(candidates.get(i)).append("\n");
        }
        return list.toString();
    }

    /**
     * Reads an answer to a numbered list as either a number or a path.
     *
     * <p>A number picks the candidate it numbers, counted from one, and a number outside the list
     * picks nothing. Any other answer picks the first candidate whose path equals it or ends with
     * it.</p>
     *
     * @param candidates the files that were listed
     * @param answer     the answer, already trimmed
     * @return the candidate picked, or empty when the answer names none of them
     */
    static Optional<Path> pick(List<Path> candidates, String answer) {
        OptionalInt number = numberIn(answer);
        if (number.isPresent()) {
            return byNumber(candidates, number.getAsInt());
        }
        return candidates.stream()
                         .filter(path -> path.toString().equals(answer) || path.toString().endsWith(answer))
                         .findFirst();
    }

    /**
     * The candidate a number names, counted from one.
     *
     * @param candidates the files that were listed
     * @param number     the number given
     * @return the candidate, or empty when the number is outside the list
     */
    static Optional<Path> byNumber(List<Path> candidates, int number) {
        int index = number - 1;
        if (index < 0 || index >= candidates.size()) {
            return Optional.empty();
        }
        return Optional.of(candidates.get(index));
    }

    /**
     * The whole number an answer is, if it is one.
     *
     * @param answer the answer, already trimmed
     * @return the number, or empty when the answer is not a whole number
     */
    static OptionalInt numberIn(String answer) {
        try {
            return OptionalInt.of(Integer.parseInt(answer));
        } catch (NumberFormatException notANumber) {
            return OptionalInt.empty();
        }
    }

    /**
     * Reads a step-context value back as the list of files it was stored as.
     *
     * <p>The step context holds plain objects, so a value that is absent, not a list, or a list
     * holding anything but paths is read as no candidates at all. The caller then reports an
     * invalid selection rather than failing on a cast.</p>
     *
     * @param value the stored value
     * @return an unmodifiable copy of the paths, or an empty list when the value is not a list of
     *         paths
     */
    static List<Path> pathsIn(Object value) {
        if (!(value instanceof List<?>)) {
            return List.of();
        }
        List<Path> paths = new ArrayList<>();
        for (Object element : (List<?>) value) {
            if (!(element instanceof Path)) {
                return List.of();
            }
            paths.add((Path) element);
        }
        return List.copyOf(paths);
    }
}
