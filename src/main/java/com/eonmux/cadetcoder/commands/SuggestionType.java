package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.prompts.PromptTemplateEngine;
import com.eonmux.cadetcoder.prompts.TemplatePromptBuilder;

import java.io.File;
import java.util.Arrays;
import java.util.Locale;

/**
 * The kinds of suggestion {@code suggest} asks the model for.
 *
 * <p>Immutable, and therefore safe to use from any thread.</p>
 */
enum SuggestionType {
    IMPROVEMENTS,
    TESTS,
    REFACTORING,
    DOCUMENTATION,
    PERFORMANCE;

    /**
     * Whether a word names a kind of suggestion.
     *
     * @param word the word, already lower-cased
     * @return whether it is one of the kinds, written in lower case
     */
    static boolean isKnown(String word) {
        return Arrays.stream(values()).anyMatch(type -> type.wordFor().equals(word));
    }

    /**
     * Whether an answer to "which kind?" says nothing at all.
     *
     * @param answer the answer, or {@code null} when none came
     * @return whether it is missing or only white space
     */
    static boolean nothingIn(String answer) {
        return answer == null || answer.trim().isEmpty();
    }

    /**
     * The request for suggestions of a kind about a file.
     *
     * @param prompts the prompt templates the request is written from
     * @param word    the kind, as the person wrote it
     * @param content the file's text
     * @return the request
     */
    static PromptData promptFor(PromptTemplateEngine prompts, String word, String content) {
        String prompt = TemplatePromptBuilder.suggest(prompts)
                                             .with("code_content", content)
                                             .with("suggestion_request",
                                                   "Please provide " + word
                                                   + " suggestions for this code")
                                             .build();
        return new PromptData("", prompt);
    }

    /**
     * Why an argument given where a suggestion type belongs is not one.
     *
     * <p>A caller that follows the outdated "suggest &lt;filepath&gt;" signature passes a path
     * first, and is told so plainly rather than only that the type is invalid.</p>
     *
     * @param given the argument as given
     * @return the reason, as a sentence
     */
    static String whyNotOne(String given) {
        return looksLikePath(given)
                ? "'" + given + "' looks like a file path, but the first argument must be a "
                  + "suggestion type."
                : "Invalid suggestion type: '" + given + "'.";
    }

    private String wordFor() {
        return name().toLowerCase(Locale.ROOT);
    }

    private static boolean looksLikePath(String arg) {
        if (arg == null) {
            return false;
        }
        String trimmed = arg.trim();
        return trimmed.contains("/") || trimmed.contains("\\") ||
               trimmed.contains(".") || new File(trimmed).exists();
    }
}
