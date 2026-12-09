package com.eonmux.cadetcoder.ai.parsing;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The JSON objects a reply holds, found without parsing it.
 *
 * <p>Extraction is done by a brace-balanced scan that respects string literals and escapes, NOT by
 * a regex. Patterns such as {@code \{[^}]*\}} or {@code \{[^{}]*"action"[^{}]*\}} stop at the first
 * {@code }}, so the documented shape - which nests a {@code parameters} object - can never be
 * captured; the JSON strategy then "fails" and the response falls through to the fuzzy parser.</p>
 */
final class JsonCandidates {

    /**
     * Fenced code block opener, e.g. {@code ```json} or {@code ```}. Used to locate a fenced
     * payload; the JSON itself is then extracted by the brace-balanced scanner.
     */
    private static final Pattern CODE_FENCE_PATTERN = Pattern.compile(
        "```[ \\t]*[a-zA-Z0-9_+-]*[ \\t]*\\r?\\n",
        Pattern.CASE_INSENSITIVE
    );

    /** How many unclosed '{' the candidate scan will step over before giving up. */
    private static final int MAX_UNBALANCED_BRACE_RETRIES = 8;

    private JsonCandidates() {}

    /**
     * Every candidate JSON object in a reply, in preference order: objects inside code fences
     * first, then any other top-level object found in the surrounding prose.
     *
     * @param response the reply
     * @return the candidates, each once, in that order
     */
    static List<String> in(String response) {
        List<String> candidates = new ArrayList<>();
        Matcher fenceMatcher = CODE_FENCE_PATTERN.matcher(response);
        while (fenceMatcher.find()) {
            int fenceEnd = response.indexOf("```", fenceMatcher.end());
            String fenced = fenceEnd >= 0
                ? response.substring(fenceMatcher.end(), fenceEnd)
                : response.substring(fenceMatcher.end());
            addBalancedObjects(fenced, candidates);
        }
        addBalancedObjects(response, candidates);
        return candidates;
    }

    /**
     * Appends every brace-balanced top-level {@code { ... }} object found in {@code text} to
     * {@code candidates}, skipping duplicates. Braces inside string literals (and escaped quotes) do
     * not affect nesting, so a value such as {@code "content": "a { b }"} cannot truncate the object.
     */
    private static void addBalancedObjects(String text, List<String> candidates) {
        int index = 0;
        int unbalancedAttempts = 0;
        while (index < text.length()) {
            int start = text.indexOf('{', index);
            if (start < 0) {
                return;
            }
            int end = findMatchingBrace(text, start);
            if (end >= 0) {
                addOnce(text.substring(start, end + 1).trim(), candidates);
                index = end + 1;
            } else if (++unbalancedAttempts > MAX_UNBALANCED_BRACE_RETRIES) {
                // An unclosed brace (e.g. one inside prose or a code snippet) must not hide a
                // complete object later in the response, so the scan resumes after it. Bounded,
                // because each retry re-scans the tail.
                return;
            } else {
                index = start + 1;
            }
        }
    }

    private static void addOnce(String candidate, List<String> candidates) {
        if (!candidate.isEmpty() && !candidates.contains(candidate)) {
            candidates.add(candidate);
        }
    }

    /**
     * Returns the index of the {@code }} that closes the {@code {} at {@code start}, or {@code -1} if
     * the object is never closed. String literals are honoured: braces and escaped characters inside
     * a double-quoted string are ignored for nesting purposes.
     */
    private static int findMatchingBrace(String text, int start) {
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = start; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else {
                    inString = c != '"';
                }
            } else if (c == '"') {
                inString = true;
            } else if (c == '{' || c == '}') {
                depth += c == '{' ? 1 : -1;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }
}
