package com.eonmux.cadetcoder.ai.parsing;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The parameters the last-resort strategy guesses from a reply for the command it guessed.
 */
final class FuzzyParameters {

    /** Anything that could be a path, quoted or not. */
    static final Pattern FILE_LIKE_PATTERN = Pattern.compile(
        "(?:['\"]([^'\"]+)['\"]|\\b([a-zA-Z]:)?[/\\\\]?(?:[\\w.-]+[/\\\\])*[\\w.-]+\\b)"
    );

    private static final Pattern QUOTED_PATTERN = Pattern.compile("['\"]([^'\"]+)['\"]");

    private static final Pattern MEANINGFUL_SEGMENT_PATTERN = Pattern.compile(
        "[a-zA-Z][a-zA-Z0-9._/-]{2,}"
    );

    /** Words too common to be what a search is for. */
    private static final Set<String> COMMON_WORDS = Set.of(
        "the", "and", "for", "are", "but", "not", "you", "all", "can", "had",
        "her", "was", "one", "our", "out", "day", "get", "has", "him", "his",
        "how", "its", "may", "new", "now", "old", "see", "two", "way", "who",
        "boy", "did", "man", "men", "put", "say", "she", "too", "use"
    );

    /** Words after which the rest of the reply is taken as the line to run. */
    private static final List<String> SHELL_LEAD_INS = List.of("run", "execute", "command");

    private FuzzyParameters() {}

    /**
     * Guesses the parameters a reply supplies for a command. A path the request mentions stands in
     * when the reply names none.
     *
     * @param response the reply
     * @param command  the command it was read as
     * @param context  what the engine knows about this turn
     * @return a fresh, mutable map of the parameters
     */
    static Map<String, Object> forCommand(String response, String command, ParsingContext context) {
        Map<String, Object> parameters = new HashMap<>();
        List<String> fileStrings = fileStringsIn(response);
        if (!fileStrings.isEmpty()) {
            parameters.put("file_path", fileStrings.get(0));
        }
        commandParameterIn(response, command)
            .ifPresent(parameter -> parameters.put(parameter.getKey(), parameter.getValue()));
        if (!parameters.containsKey("file_path")) {
            List<String> contextPaths = context.extractPotentialFilePaths();
            if (!contextPaths.isEmpty()) {
                parameters.put("file_path", contextPaths.get(0));
            }
        }
        return parameters;
    }

    /** The one parameter the command takes from the text beyond its file, if the text holds it. */
    private static Optional<Map.Entry<String, String>> commandParameterIn(String response, String command) {
        List<String> quotedStrings = quotedIn(response);
        return switch (command) {
            case "grep", "search" -> searchPatternIn(response, quotedStrings).map(pattern -> Map.entry("pattern", pattern));
            case "bash" -> Optional.ofNullable(shellLineIn(response)).map(line -> Map.entry("command", line));
            // The first quoted string is taken to be the file, so the content is the second.
            case "write" -> quotedStrings.size() > 1
                ? Optional.of(Map.entry("content", quotedStrings.get(1)))
                : Optional.empty();
            default -> Optional.empty();
        };
    }

    /** The first quoted string, else the first segment that is not a common word. */
    private static Optional<String> searchPatternIn(String response, List<String> quotedStrings) {
        if (!quotedStrings.isEmpty()) {
            return Optional.of(quotedStrings.get(0));
        }
        return meaningfulSegmentsIn(response).stream().findFirst();
    }

    private static List<String> fileStringsIn(String response) {
        List<String> files = new ArrayList<>();
        Matcher matcher = FILE_LIKE_PATTERN.matcher(response);
        while (matcher.find()) {
            String match = matcher.group(1) != null ? matcher.group(1) : matcher.group();
            if (couldBeFilePath(match)) {
                files.add(match);
            }
        }
        return files;
    }

    private static List<String> quotedIn(String response) {
        List<String> quoted = new ArrayList<>();
        Matcher matcher = QUOTED_PATTERN.matcher(response);
        while (matcher.find()) {
            quoted.add(matcher.group(1));
        }
        return quoted;
    }

    /** Words of four or more characters that are not common ones, in order. */
    private static List<String> meaningfulSegmentsIn(String response) {
        List<String> segments = new ArrayList<>();
        Matcher matcher = MEANINGFUL_SEGMENT_PATTERN.matcher(response);
        while (matcher.find()) {
            String segment = matcher.group();
            if (segment.length() > 3 && !COMMON_WORDS.contains(segment.toLowerCase())) {
                segments.add(segment);
            }
        }
        return segments;
    }

    /**
     * Whatever follows the first word that introduces a line to run, from its first letter.
     *
     * @return the line, or {@code null} when no such word is followed by one
     */
    private static String shellLineIn(String response) {
        for (String keyword : SHELL_LEAD_INS) {
            int index = response.toLowerCase().indexOf(keyword);
            if (index >= 0) {
                String remainder = response.substring(index + keyword.length()).trim()
                                           .replaceAll("^[^a-zA-Z]*", "");
                if (!remainder.isEmpty()) {
                    return remainder;
                }
            }
        }
        return null;
    }

    private static boolean couldBeFilePath(String str) {
        return str.contains(".")
               && (str.contains("/") || str.contains("\\") || str.matches(".*\\.[a-zA-Z]{1,4}$"))
               && str.length() > 3
               && !str.contains(" ");
    }
}
