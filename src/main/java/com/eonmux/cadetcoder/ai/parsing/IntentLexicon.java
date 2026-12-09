package com.eonmux.cadetcoder.ai.parsing;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The phrases that signal each command in prose, and how strongly a reply signals one.
 *
 * <p>Immutable, so it is shared by every thread that parses.</p>
 */
final class IntentLexicon {

    /** Command to the phrases that signal it, in the order the table is filled. */
    private static final List<Map.Entry<String, Set<String>>> PHRASES = List.of(
        Map.entry("read", Set.of(
            "read", "show", "display", "view", "examine", "look at", "see", "check",
            "print", "output", "content", "what is in", "what's in")),
        Map.entry("write", Set.of(
            "write", "create", "save", "generate", "make", "produce", "output to",
            "put", "store", "build")),
        Map.entry("edit", Set.of(
            "edit", "modify", "change", "update", "fix", "alter", "revise", "correct",
            "replace", "substitute", "refactor")),
        Map.entry("grep", Set.of(
            "search", "find", "look for", "grep", "locate", "seek", "hunt for",
            "scan for", "filter", "match", "pattern")),
        Map.entry("bash", Set.of(
            "run", "execute", "command", "bash", "shell", "terminal", "cmd",
            "launch", "start", "invoke")),
        Map.entry("analyze", Set.of(
            "analyze", "review", "inspect", "study", "examine", "evaluate",
            "assess", "understand", "investigate")),
        Map.entry("explain", Set.of(
            "explain", "describe", "tell me about", "what does", "how does",
            "clarify", "detail", "elaborate")),
        Map.entry("ls", Set.of(
            "list", "ls", "dir", "directory", "files", "contents", "show files",
            "what files", "browse")));

    /**
     * {@link #PHRASES} as a {@link HashMap} filled in that order, because which of two equally
     * strong intents wins follows its iteration order.
     */
    private static final Map<String, Set<String>> INTENT_PATTERNS = intentPatterns();

    private IntentLexicon() {}

    private static Map<String, Set<String>> intentPatterns() {
        Map<String, Set<String>> patterns = new HashMap<>();
        PHRASES.forEach(entry -> patterns.put(entry.getKey(), entry.getValue()));
        return Collections.unmodifiableMap(patterns);
    }

    /**
     * The command a reply signals most strongly.
     *
     * <p>Each phrase found counts one, and one and a half when the reply opens with it; the total is
     * divided by how many phrases the command has, so a command with many phrases is not favoured
     * for having them.</p>
     *
     * @param lowerResponse the reply, lower-cased
     * @return the strongest command, empty when no phrase of any command appears
     */
    static Optional<String> strongestIntentIn(String lowerResponse) {
        Map<String, Double> intentScores = new HashMap<>();
        for (Map.Entry<String, Set<String>> entry : INTENT_PATTERNS.entrySet()) {
            Set<String> patterns = entry.getValue();
            double score = 0.0;
            for (String pattern : patterns) {
                if (lowerResponse.contains(pattern)) {
                    score += lowerResponse.startsWith(pattern) ? 1.5 : 1.0;
                }
            }
            if (score > 0) {
                intentScores.put(entry.getKey(), score / patterns.size());
            }
        }
        return intentScores.entrySet().stream()
            .max(Map.Entry.comparingByValue())
            .map(Map.Entry::getKey);
    }

    /**
     * How much of a command's vocabulary a reply uses.
     *
     * @param lowerResponse the reply, lower-cased
     * @param command       the command
     * @return the share of the command's phrases that appear, {@code 0.0} for a command with none
     */
    static double strengthOf(String lowerResponse, String command) {
        Set<String> patterns = INTENT_PATTERNS.get(command);
        if (patterns == null) {
            return 0.0;
        }
        long matches = patterns.stream().filter(lowerResponse::contains).count();
        return (double) matches / patterns.size();
    }
}
