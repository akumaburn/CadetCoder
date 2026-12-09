package com.eonmux.cadetcoder.ai.parsing;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The parameters a sentence supplies for the command it was read as: the paths, quoted text and
 * numbers it holds, assigned to the parameters that command takes.
 */
final class SemanticParameters {

    private static final Pattern FILE_PATH_PATTERN = Pattern.compile(
        "(?:['\"]([^'\"]+\\.[a-zA-Z0-9]{1,4})['\"]|\\b([a-zA-Z]:)?[/\\\\]?(?:[\\w.-]+[/\\\\])*[\\w.-]+\\.[a-zA-Z0-9]{1,4}\\b|\\b[\\w.-]+\\.[a-zA-Z0-9]{1,4}\\b)"
    );

    private static final Pattern QUOTED_CONTENT_PATTERN = Pattern.compile("['\"]([^'\"]+)['\"]");

    private static final Pattern NUMBER_PATTERN = Pattern.compile("\\b(\\d+)\\b");

    /** Words that, named in a search request, become a pattern matching their declarations. */
    private static final List<String> SEARCH_KEYWORDS =
            List.of("class", "function", "method", "variable", "import", "public", "private");

    /** Phrases that stand for a well-known shell line, tried in this order. */
    private static final CueTable SHELL_PHRASES = CueTable.of(List.of(
            Map.entry("ls -la", List.of("list", "directory")),
            Map.entry("df -h", List.of("disk space", "space")),
            Map.entry("ps aux", List.of("processes", "running"))));

    /** Words after which the rest of the sentence is taken as the line to run. */
    private static final List<String> SHELL_LEAD_INS = List.of("run", "execute", "command");

    private SemanticParameters() {}

    /**
     * Reads the parameters a sentence supplies for a command.
     *
     * @param response the sentence
     * @param command  the command it was read as
     * @return a fresh, mutable map of the parameters
     */
    static Map<String, Object> forCommand(String response, String command) {
        Map<String, Object> parameters = new HashMap<>();
        Mentions mentions = Mentions.in(response);
        if (!mentions.filePaths().isEmpty()) {
            parameters.put("file_path", mentions.filePaths().get(0));
        }
        // Replayed in the order they were read, so the map iterates as one filled while reading does.
        commandParametersIn(response, command, mentions).forEach(parameters::put);
        return parameters;
    }

    /** The paths, quoted text and numbers a sentence holds, each in the order it appears. */
    private record Mentions(List<String> filePaths, List<String> quoted, List<Integer> numbers) {

        static Mentions in(String response) {
            return new Mentions(filePathsIn(response), quotedIn(response), numbersIn(response));
        }
    }

    /** The parameters the command takes from the reply beyond its first file. */
    private static Map<String, Object> commandParametersIn(String response, String command, Mentions mentions) {
        return switch (command) {
            case "read", "write", "edit", "analyze", "explain" -> fileTarget(mentions);
            case "grep" -> search(response, mentions);
            case "bash" -> Optional.ofNullable(shellLineIn(response))
                .<Map<String, Object>>map(line -> Map.of("command", line))
                .orElseGet(Map::of);
            case "ls" -> listing(mentions);
            default -> Map.of();
        };
    }

    /** The file is the main parameter; it may be quoted rather than recognisable as a path. */
    private static Map<String, Object> fileTarget(Mentions mentions) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        if (mentions.filePaths().isEmpty() && !mentions.quoted().isEmpty()) {
            parameters.put("file_path", mentions.quoted().get(0));
        }
        if (!mentions.numbers().isEmpty()) {
            parameters.put("limit", mentions.numbers().get(0));
        }
        return parameters;
    }

    /** The pattern is the main parameter, then an optional path to search. */
    private static Map<String, Object> search(String response, Mentions mentions) {
        List<String>        filePaths  = mentions.filePaths();
        List<String>        quoted     = mentions.quoted();
        Map<String, Object> parameters = new LinkedHashMap<>();
        if (!quoted.isEmpty()) {
            parameters.put("pattern", quoted.get(0));
        } else {
            searchPatternIn(response).ifPresent(pattern -> parameters.put("pattern", pattern));
        }
        if (filePaths.size() > 1) {
            parameters.put("path", filePaths.get(1));
        } else if (filePaths.isEmpty() && quoted.size() > 1) {
            parameters.put("path", quoted.get(1));
        }
        return parameters;
    }

    /** The path is optional. */
    private static Map<String, Object> listing(Mentions mentions) {
        if (!mentions.filePaths().isEmpty()) {
            return Map.of("path", mentions.filePaths().get(0));
        }
        if (!mentions.quoted().isEmpty()) {
            return Map.of("path", mentions.quoted().get(0));
        }
        return Map.of();
    }

    private static List<String> filePathsIn(String response) {
        List<String> paths = new ArrayList<>();
        Matcher matcher = FILE_PATH_PATTERN.matcher(response);
        while (matcher.find()) {
            String path = matcher.group(1) != null ? matcher.group(1) : matcher.group();
            if (!path.trim().isEmpty()) {
                paths.add(path.trim());
            }
        }
        return paths;
    }

    private static List<String> quotedIn(String response) {
        List<String> quoted = new ArrayList<>();
        Matcher matcher = QUOTED_CONTENT_PATTERN.matcher(response);
        while (matcher.find()) {
            quoted.add(matcher.group(1));
        }
        return quoted;
    }

    /** The numbers that fit an {@code int}; a longer run of digits is no line count. */
    private static List<Integer> numbersIn(String response) {
        List<Integer> numbers = new ArrayList<>();
        Matcher matcher = NUMBER_PATTERN.matcher(response);
        while (matcher.find()) {
            String digits = matcher.group(1);
            if (new BigInteger(digits).bitLength() < Integer.SIZE) {
                numbers.add(Integer.parseInt(digits));
            }
        }
        return numbers;
    }

    private static Optional<String> searchPatternIn(String response) {
        String lowerResponse = response.toLowerCase();
        return SEARCH_KEYWORDS.stream()
            .filter(lowerResponse::contains)
            .findFirst()
            .map(keyword -> keyword + ".*");
    }

    /**
     * The shell line a sentence asks for: a well-known line its phrasing names, or else whatever
     * follows the word that introduced it.
     *
     * @return the line, or {@code null} when the sentence names none
     */
    private static String shellLineIn(String response) {
        String lowerResponse = response.toLowerCase();
        Optional<String> wellKnown = SHELL_PHRASES.firstCuedIn(lowerResponse);
        if (wellKnown.isPresent()) {
            return wellKnown.get();
        }
        for (String keyword : SHELL_LEAD_INS) {
            int index = lowerResponse.indexOf(keyword);
            if (index >= 0) {
                String remainder = response.substring(index + keyword.length()).trim();
                if (!remainder.isEmpty()) {
                    return remainder;
                }
            }
        }
        return null;
    }
}
