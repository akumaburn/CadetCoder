package com.eonmux.cadetcoder.ai.parsing;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reading a parameter value a model wrote as the shape a command needs.
 *
 * <p>A model writes the same parameter as a string, a number, a list or an object, depending on
 * the front end it used and on its mood. Every reader of a parameter has to make the same choices
 * about those shapes, and made in one place they cannot drift: a list is a batch for one command,
 * an argv for the shell runner, and a first choice for a command that takes one value.</p>
 */
final class ParameterValues {

    private ParameterValues() {
    }

    /**
     * The text of a SCALAR parameter value, or {@code null} when the value is structured.
     *
     * <p>{@code JSONSchemaParser} preserves a JSON object as a {@code Map} and an array as a
     * {@code List}, so a parameter can hold a structure that a scalar-shaped command arm has no way
     * to use. Calling {@code toString()} on it would put {@code {old_string=a, new_string=b}} on the
     * command line as one argument. An arm that does not understand a structure is better off
     * treating it as absent -- it then falls back on whatever it does with a missing parameter,
     * which is at worst a clear error rather than a plausible-looking wrong one.</p>
     *
     * @param value the raw parameter value (may be {@code null})
     * @return the scalar text, or {@code null} for {@code null}, a collection or a map
     */
    static String scalarText(Object value) {
        if (value == null || value instanceof Collection || value instanceof Map) {
            return null;
        }
        return value.toString();
    }

    /**
     * A usable, trimmed path from a value that may be a plain string or a collection, in which case
     * its first non-blank element is used.
     *
     * @param value the raw parameter value (may be {@code null})
     * @return the path, or {@code null} when no non-blank path is available
     */
    static String firstPathString(Object value) {
        if (value instanceof Collection<?> elements) {
            for (Object element : elements) {
                String text = nonBlankTrimmed(scalarText(element));
                if (text != null) {
                    return text;
                }
            }
            return null;
        }
        return nonBlankTrimmed(scalarText(value));
    }

    /**
     * Coerces a parameter value to a single argument string without a hard {@code (String)} cast.
     *
     * <p>A {@code List}, which the model may emit for a field expected to be scalar such as a
     * {@code pattern} array, yields its first non-blank element rather than throwing
     * {@link ClassCastException} or emitting a {@code "[a, b]"} blob.</p>
     *
     * @param value the raw parameter value (may be {@code null})
     * @return the text, or {@code null} when there is no usable value
     */
    static String asString(Object value) {
        if (value instanceof Collection) {
            return firstPathString(value);
        }
        return scalarText(value);
    }

    /**
     * The first of several spellings of one parameter that has a value.
     *
     * @param parameters the action's parameters
     * @param keys       the spellings, in the order they are preferred
     * @return the value as {@link #asString} reads it, or {@code null} when no spelling has one
     */
    static String firstString(Map<String, Object> parameters, String... keys) {
        for (String key : keys) {
            String value = asString(parameters.get(key));
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    /**
     * Coerces a parameter into a list of strings.
     *
     * <p>A model may supply a batch of paths as a JSON array, as a single whitespace- or
     * comma-separated string, or as one plain value; all three mean the same thing, so all three are
     * accepted rather than silently yielding an empty batch.</p>
     *
     * @param value the raw parameter value (may be {@code null})
     * @return the coerced list, never {@code null}
     */
    static List<String> asStringList(Object value) {
        List<String> result = new ArrayList<>();
        if (value instanceof Collection<?> elements) {
            for (Object element : elements) {
                String text = nonBlankTrimmed(asString(element));
                if (text != null) {
                    result.add(text);
                }
            }
            return result;
        }
        String text = nonBlankTrimmed(asString(value));
        if (text == null) {
            return result;
        }
        for (String part : text.split("[,\\s]+")) {
            if (!part.isEmpty()) {
                result.add(part);
            }
        }
        return result;
    }

    /**
     * Coerces a parameter value to a single shell command line.
     *
     * <p>Unlike {@link #asString(Object)}, a {@code List} is JOINED with spaces rather than reduced
     * to its first element: for a shell command the list is the argv of ONE command
     * ({@code ["ls","-la"]}), so keeping only {@code "ls"} would execute a different command than
     * the model requested.</p>
     *
     * @param value the raw parameter value (may be {@code null})
     * @return the command line, or {@code null} when there is no usable value
     */
    static String asCommandLine(Object value) {
        if (!(value instanceof Collection<?> elements)) {
            return scalarText(value);
        }
        List<String> parts = new ArrayList<>();
        for (Object element : elements) {
            String text = nonBlankTrimmed(scalarText(element));
            if (text != null) {
                parts.add(text);
            }
        }
        return parts.isEmpty() ? null : String.join(" ", parts);
    }

    /**
     * Whether any of the given parameter keys is present and truthy -- a {@code Boolean} {@code true}
     * or a {@code String} parsing to {@code true}.
     *
     * <p>Lets an arm translate the boolean-flag aliases a model may emit ({@code ignore_case},
     * {@code ignore-case}) into the single CLI flag its command expects.</p>
     *
     * @param parameters the action's parameters
     * @param keys       the spellings to accept
     * @return whether the flag was asked for
     */
    static boolean flagTrue(Map<String, Object> parameters, String... keys) {
        for (String key : keys) {
            Object value = parameters.get(key);
            if (Boolean.TRUE.equals(value)
                || value instanceof String text && Boolean.parseBoolean(text.trim())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Re-keys a map so that {@code old_string}, {@code oldString}, {@code OLD-STRING} and
     * {@code oldstring} are all the same key. Spelling is the model's choice, not the schema's.
     *
     * @param source the map as written; entries with a {@code null} key are left out
     * @return a new map, the first spelling of each key winning
     */
    static Map<String, Object> normalizedKeys(Map<?, ?> source) {
        Map<String, Object> normalized = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : source.entrySet()) {
            if (entry.getKey() != null) {
                normalized.putIfAbsent(normalizeKey(entry.getKey().toString()), entry.getValue());
            }
        }
        return normalized;
    }

    /**
     * The one spelling rule: lower case, with {@code _} and {@code -} removed.
     *
     * @param key the key as written
     * @return its normalised spelling
     */
    static String normalizeKey(String key) {
        return key.toLowerCase().replace("_", "").replace("-", "");
    }

    private static String nonBlankTrimmed(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
