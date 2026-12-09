package com.eonmux.cadetcoder.ai.parsing;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a plain {@code <action>text</action>} tag asks for, inferred from its text.
 */
final class ActionTagProse {

    /** Command names that, written anywhere in the text, are taken to be the command, in this order. */
    private static final List<String> COMMAND_KEYWORDS = List.of(
            "read", "write", "edit", "grep", "search", "bash", "execute", "analyze", "explain",
            "list", "ls");

    /** Verbs that imply a command when no command is named, tried in this order. */
    private static final CueTable VERB_GROUPS = CueTable.of(List.of(
            Map.entry("read", List.of("show", "display", "view")),
            Map.entry("write", List.of("create", "save")),
            Map.entry("edit", List.of("modify", "change", "update")),
            Map.entry("grep", List.of("find", "look for")),
            Map.entry("bash", List.of("run", "command"))));

    private static final Pattern QUOTED = Pattern.compile("[\"']([^\"']+)[\"']");

    private ActionTagProse() {}

    /**
     * The command the text names or implies.
     *
     * @param content the tag's text
     * @param context what the engine knows about this turn, consulted when the text names nothing
     * @return the command, or {@code null} when neither the text nor the context suggests one
     */
    static String commandIn(String content, ParsingContext context) {
        String lowerContent = content.toLowerCase();
        for (String keyword : COMMAND_KEYWORDS) {
            if (lowerContent.contains(keyword)) {
                return keyword;
            }
        }
        return VERB_GROUPS.firstCuedIn(lowerContent).orElseGet(context::suggestCommand);
    }

    /**
     * The parameters the text supplies for a command.
     *
     * <p>A path named in the tag wins over one merely mentioned in the request. Reading only the
     * request meant {@code <action>read src/Main.java</action>} dropped {@code src/Main.java} and
     * read whichever file the user had happened to name earlier -- a different file, silently.</p>
     *
     * @param content the tag's text
     * @param command the command the text was read as
     * @param context what the engine knows about this turn
     * @return a fresh, mutable map of the parameters
     */
    static Map<String, Object> parametersIn(String content, String command, ParsingContext context) {
        Map<String, Object> parameters = new HashMap<>();
        List<String> potentialPaths = ParsingContext.extractPotentialFilePaths(content);
        if (potentialPaths.isEmpty()) {
            potentialPaths = context.extractPotentialFilePaths();
        }
        if (!potentialPaths.isEmpty()) {
            parameters.put("file_path", potentialPaths.get(0));
        }

        List<String> quotedStrings = quotedIn(content);
        if (!quotedStrings.isEmpty() && (command.equals("grep") || command.equals("search"))) {
            parameters.put("pattern", quotedStrings.get(0));
        } else if (command.equals("write") && quotedStrings.size() > 1) {
            parameters.put("content", quotedStrings.get(1));
        }
        return parameters;
    }

    private static List<String> quotedIn(String content) {
        List<String> quotedStrings = new ArrayList<>();
        Matcher quotedMatcher = QUOTED.matcher(content);
        while (quotedMatcher.find()) {
            quotedStrings.add(quotedMatcher.group(1));
        }
        return quotedStrings;
    }
}
