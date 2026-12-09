package com.eonmux.cadetcoder.commands;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Finds the registered command names closest to one that names nothing, so that "Unknown command:
 * raed" can say what was probably meant.
 *
 * <p>Stateless, and therefore safe to call from any thread.</p>
 */
final class CommandNameSuggestions {

    private CommandNameSuggestions() {
    }

    /**
     * Suggests registered command names close to {@code name}, best match first.
     *
     * @param name          the name the user typed
     * @param knownCommands the registered command names
     * @param limit         the maximum number of suggestions
     * @return matching names, closest first; never {@code null}
     */
    static List<String> suggest(String name, Set<String> knownCommands, int limit) {
        if (name == null || name.trim().isEmpty() || knownCommands == null || limit <= 0) {
            return Collections.emptyList();
        }
        String       target = InputRouter.normalizeName(name);
        List<String> known  = new ArrayList<>(InputRouter.normalizeKnown(knownCommands));
        Collections.sort(known);

        // Prefix matches first: they are what a user who stopped typing early meant.
        Set<String> ordered = prefixMatches(target, known);
        ordered.addAll(nearMisses(target, known, ordered));

        List<String> result = new ArrayList<>(ordered);
        return result.size() > limit ? result.subList(0, limit) : result;
    }

    /** The names that start with {@code target}, or that {@code target} starts with, in order. */
    private static Set<String> prefixMatches(String target, List<String> known) {
        Set<String> matches = new LinkedHashSet<>();
        for (String candidate : known) {
            if (candidate.startsWith(target) || target.startsWith(candidate)) {
                matches.add(candidate);
            }
        }
        return matches;
    }

    /**
     * The names within a few edits of {@code target}, closest first. The tolerance scales with the
     * length of the word, so short names do not match everything.
     */
    private static List<String> nearMisses(String target, List<String> known, Set<String> excluded) {
        int          tolerance  = Math.max(1, target.length() / 3);
        List<String> byDistance = new ArrayList<>();
        for (String candidate : known) {
            if (!excluded.contains(candidate) && editDistance(target, candidate) <= tolerance) {
                byDistance.add(candidate);
            }
        }
        byDistance.sort((a, b) -> Integer.compare(editDistance(target, a), editDistance(target, b)));
        return byDistance;
    }

    /**
     * Optimal string alignment (Damerau-Levenshtein) distance, used only for short command names.
     *
     * <p>Transpositions count as ONE edit, not two. Plain Levenshtein scores the single most common
     * typing mistake -- swapping two adjacent letters -- as distance 2, which would put {@code raed}
     * out of range of {@code read} and produce no suggestion at all for the very case suggestions
     * exist for.</p>
     */
    private static int editDistance(String a, String b) {
        int rows = a.length() + 1;
        int cols = b.length() + 1;
        int[][] distance = new int[rows][cols];

        for (int i = 0; i < rows; i++) {
            distance[i][0] = i;
        }
        for (int j = 0; j < cols; j++) {
            distance[0][j] = j;
        }
        for (int i = 1; i < rows; i++) {
            for (int j = 1; j < cols; j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                distance[i][j] = Math.min(distance[i - 1][j - 1] + cost,
                        Math.min(distance[i - 1][j] + 1, distance[i][j - 1] + 1));
                if (i > 1 && j > 1
                        && a.charAt(i - 1) == b.charAt(j - 2)
                        && a.charAt(i - 2) == b.charAt(j - 1)) {
                    distance[i][j] = Math.min(distance[i][j], distance[i - 2][j - 2] + cost);
                }
            }
        }
        return distance[rows - 1][cols - 1];
    }
}
