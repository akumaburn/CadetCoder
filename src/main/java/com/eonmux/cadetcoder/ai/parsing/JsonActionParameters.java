package com.eonmux.cadetcoder.ai.parsing;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * The parameters of an action written as a JSON object, whether nested under {@code parameters} or
 * placed flat beside the action.
 */
final class JsonActionParameters {

    /**
     * The parameter field names recognised when a model places them flat at the top level (rather
     * than inside a {@code parameters} sub-object). Only these keys are absorbed, so
     * arbitrary/structural fields (action, reasoning, confidence, or a stray comment/id) can never
     * leak into the positional argument stream. Compared lower-case. Covers the parameters used
     * across the command set: file targets, read pagination, grep/glob, write content, bash command,
     * multiedit edits, web.
     */
    private static final Set<String> RECOGNIZED_PARAM_KEYS = Set.of(
            "file_path", "filepath", "filename", "file", "files", "path", "paths",
            "limit", "offset", "pattern", "include", "content", "command", "cmd",
            "edits", "query", "url");

    /** The names a single target may be given, consulted in this order. */
    private static final List<String> FILE_ALIASES = List.of("file", "filepath", "filename", "path");

    /** The names a list of targets may be given, consulted after {@link #FILE_ALIASES}. */
    private static final List<String> FILE_LIST_ALIASES = List.of("files", "paths");

    private JsonActionParameters() {}

    /**
     * The parameters of an action object.
     *
     * <p>A nested {@code parameters} (or {@code params}) object is read first; then only RECOGNISED
     * parameter fields the model placed flat at the top level are absorbed (the common real-world
     * shape, e.g. {@code {"action":"read","files":[...]}}). Restricting to a known key set is
     * deliberate: merging arbitrary keys would let a stray field (a comment, id, note) leak into
     * the positional argument stream and silently corrupt e.g. written file content. A nested value
     * wins over a flat duplicate. Last, the many file aliases a model may use collapse into the
     * single canonical {@code file_path} the downstream command and validator understand.</p>
     *
     * @param rootNode  the action object
     * @param actionKey the field that supplied the verb, which is never also a parameter
     * @return a fresh, mutable map of the parameters
     */
    static Map<String, Object> of(JsonNode rootNode, String actionKey) {
        JsonNode paramsNode = firstPresent(rootNode, "parameters", "params");
        Map<String, Object> parameters = paramsNode != null && paramsNode.isObject()
            ? fieldsOf(paramsNode, HashMap::new)
            : new HashMap<>();
        // Replayed in the order they were read, so the map iterates as one filled while reading does.
        recognizedTopLevelParameters(rootNode, parameters.keySet(), actionKey).forEach(parameters::put);
        if (!hasNonBlankString(parameters.get("file_path"))) {
            aliasedFileTargetIn(parameters).ifPresent(target -> parameters.put("file_path", target));
        }
        return parameters;
    }

    /**
     * Returns the first present, non-null child node among {@code keys}, or {@code null}.
     *
     * @param node the object to look in
     * @param keys the field names, in order of preference
     * @return the node, or {@code null} when none is present
     */
    static JsonNode firstPresent(JsonNode node, String... keys) {
        String key = firstPresentKey(node, keys);
        return key == null ? null : node.get(key);
    }

    /**
     * Returns the first key among {@code keys} that is present and non-null on {@code node}.
     *
     * @param node the object to look in
     * @param keys the field names, in order of preference
     * @return the key, or {@code null} when none is present
     */
    static String firstPresentKey(JsonNode node, String... keys) {
        for (String key : keys) {
            if (node.has(key) && !node.get(key).isNull()) {
                return key;
            }
        }
        return null;
    }

    /** Puts every field of an object into {@code into}, converted, in the object's order. */
    private static Map<String, Object> fieldsOf(JsonNode objectNode, Supplier<Map<String, Object>> emptyMap) {
        Map<String, Object> into = emptyMap.get();
        Iterator<Map.Entry<String, JsonNode>> fields = objectNode.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            into.put(field.getKey(), convertValue(field.getValue()));
        }
        return into;
    }

    /**
     * Converts a JSON value node to the plain Java value it denotes: {@code String}, {@code Integer},
     * {@code Double}, {@code Boolean}, {@code List} for an array, {@code Map} for an object, and
     * {@code null} for JSON null.
     *
     * <p>Structure is preserved rather than flattened. Reduced with {@code element.asText()}, which
     * Jackson defines as the empty string for a container node, the {@code edits} array of a
     * multiedit, an array of objects, would arrive as {@code ["", "", ""]} and every edit would be
     * lost while the action still reported success. An object passed through {@code toString()}
     * becomes a brace-blob that no consumer can read back.</p>
     *
     * @param valueNode the node to convert
     * @return the converted value, {@code null} for a JSON null node
     */
    private static Object convertValue(JsonNode valueNode) {
        if (valueNode == null || valueNode.isNull()) {
            return null;
        }
        if (valueNode.isNumber()) {
            return valueNode.isInt() ? (Object) valueNode.asInt() : (Object) valueNode.asDouble();
        }
        if (valueNode.isBoolean()) {
            return valueNode.asBoolean();
        }
        if (valueNode.isArray()) {
            List<Object> arrayValues = new ArrayList<>();
            valueNode.forEach(element -> arrayValues.add(convertValue(element)));
            return arrayValues;
        }
        if (valueNode.isObject()) {
            // Insertion-ordered, so a nested object read back out keeps the order the model wrote it
            // in -- which is the order a human reading the recovered action would expect.
            return fieldsOf(valueNode, LinkedHashMap::new);
        }
        return valueNode.asText();
    }

    /**
     * Merges the RECOGNISED top-level parameter fields of {@code rootNode} into {@code parameters}.
     * The field that supplied the action verb ({@code actionKey}) is never absorbed, keys already set
     * from an explicit sub-object are not overwritten, and any field not in
     * {@link #RECOGNIZED_PARAM_KEYS} is ignored.
     */
    private static Map<String, Object> recognizedTopLevelParameters(JsonNode rootNode, Set<String> present,
                                                                    String actionKey) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        Iterator<Map.Entry<String, JsonNode>> fields = rootNode.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            String key = field.getKey();
            if (!key.equals(actionKey)
                    && RECOGNIZED_PARAM_KEYS.contains(key.toLowerCase())
                    && !present.contains(key)) {
                parameters.put(key, convertValue(field.getValue()));
            }
        }
        return parameters;
    }

    /**
     * Ensures a canonical {@code file_path} parameter exists when the model expressed the target via
     * an alias. Single-value aliases and then list aliases are consulted in order, a list for its
     * first non-blank element. Does nothing when {@code file_path} is already set. A list value is
     * consulted ONLY element-wise: an empty or all-blank list never falls through to a stringified
     * {@code "[]"} path.
     */
    private static Optional<String> aliasedFileTargetIn(Map<String, Object> parameters) {
        return Stream.concat(FILE_ALIASES.stream(), FILE_LIST_ALIASES.stream())
            .map(key -> targetIn(parameters.get(key)))
            .filter(Objects::nonNull)
            .findFirst();
    }

    /** The target an alias value names: a list's first non-blank element, or a non-blank string. */
    private static String targetIn(Object value) {
        if (value instanceof List<?> list) {
            for (Object element : list) {
                if (hasNonBlankString(element)) {
                    return element.toString().trim();
                }
            }
            return null;
        }
        return hasNonBlankString(value) ? value.toString().trim() : null;
    }

    private static boolean hasNonBlankString(Object value) {
        return value != null && !value.toString().trim().isEmpty();
    }
}
