package com.eonmux.cadetcoder.ai.parsing;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * The child elements of a structured {@code <action>} tag, read as the action's parameters and
 * rationale.
 *
 * <p>A model names the same thing several ways -- {@code <file>}, {@code <path>},
 * {@code <filepath>} -- so each spelling is stored under the one parameter the dispatcher reads. An
 * element with no known spelling is kept under its own name.</p>
 */
final class ActionTagElements {

    private static final String COMMAND = "command";

    /** The elements that carry the rationale rather than a parameter. */
    private static final Set<String> REASONING = Set.of("reasoning", "reason", "explanation");

    /** The elements that carry a line limit, stored as a number when they hold one. */
    private static final Set<String> LIMIT = Set.of("limit", "max", "count");

    /** Element name to the parameter it stands for. */
    private static final Map<String, String> PARAMETER_FOR = Map.ofEntries(
            Map.entry("file_path", "file_path"), Map.entry("filepath", "file_path"),
            Map.entry("path", "file_path"), Map.entry("file", "file_path"),
            Map.entry("pattern", "pattern"), Map.entry("search", "pattern"),
            Map.entry("query", "pattern"),
            Map.entry("content", "content"), Map.entry("text", "content"),
            Map.entry("data", "content"));

    private ActionTagElements() {}

    /**
     * The parameters the elements amount to, the command and rationale left out.
     *
     * @param elements element name to text, in the order they are to be applied; where two
     *                 elements stand for one parameter, the later wins
     * @return a fresh, mutable map of the parameters
     */
    static Map<String, Object> parametersIn(Map<String, String> elements) {
        Map<String, Object> parameters = new HashMap<>();
        for (Map.Entry<String, String> entry : elements.entrySet()) {
            String name = entry.getKey().toLowerCase();
            if (COMMAND.equals(name) || REASONING.contains(name)) {
                continue;
            }
            if (LIMIT.contains(name)) {
                parameters.put("limit", integerOrText(entry.getValue()));
            } else {
                parameters.put(PARAMETER_FOR.getOrDefault(name, name), entry.getValue());
            }
        }
        return parameters;
    }

    /**
     * The rationale the elements carry.
     *
     * @param elements element name to text, in the same order {@link #parametersIn} applies them
     * @return the text of the last rationale element, empty when there is none
     */
    static String reasoningIn(Map<String, String> elements) {
        String reasoning = "";
        for (Map.Entry<String, String> entry : elements.entrySet()) {
            if (REASONING.contains(entry.getKey().toLowerCase())) {
                reasoning = entry.getValue();
            }
        }
        return reasoning;
    }

    private static Object integerOrText(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return value;
        }
    }
}
