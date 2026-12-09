package com.eonmux.cadetcoder.ai.parsing.toolcalls;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Finding and reading the JSON a model embeds in prose.
 *
 * <h2>Why the extent of the JSON is scanned rather than matched</h2>
 *
 * <p>Most tool-call notations are a marker followed by a JSON value: {@code [TOOL_CALLS]} then an
 * array, {@code <|python_tag|>} then an object, {@code <|message|>} then an object. Where the value
 * ends is a question about nesting, and a regular expression cannot count nesting -- a pattern that
 * stops at the first {@code }} truncates every call whose arguments hold an object, and one that
 * stops at the last swallows whatever prose follows. Both produce a JSON parse failure on a reply
 * that was perfectly well formed, so the extent is scanned with the brace depth counted and string
 * literals skipped.</p>
 */
final class JsonText {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private JsonText() {
    }

    /**
     * The complete JSON object or array that begins at or after an offset.
     *
     * @param text the reply being read
     * @param from the offset to begin looking at
     * @return the JSON value's text, or {@code null} when none begins there or it is never closed
     */
    static String valueAt(String text, int from) {
        int start = from;
        while (start < text.length() && Character.isWhitespace(text.charAt(start))) {
            start++;
        }
        if (start >= text.length()) {
            return null;
        }
        char opening = text.charAt(start);
        char closing = closingFor(opening);
        if (closing == 0) {
            return null;
        }
        int end = closingIndex(text, start, opening, closing);
        return end < 0 ? null : text.substring(start, end + 1);
    }

    /** @return the bracket that closes {@code opening}, or {@code 0} when it opens no JSON value */
    private static char closingFor(char opening) {
        if (opening == '{') {
            return '}';
        }
        return opening == '[' ? ']' : 0;
    }

    /**
     * Where the value opened at {@code start} closes. String literals are skipped, escapes
     * included, so a bracket inside one does not count.
     *
     * @return the index of the closing bracket, or {@code -1} when the value is never closed
     */
    private static int closingIndex(String text, int start, char opening, char closing) {
        int     depth    = 0;
        boolean inString = false;
        boolean escaped  = false;
        for (int at = start; at < text.length(); at++) {
            char character = text.charAt(at);
            if (escaped) {
                escaped = false;
            } else if (inString) {
                escaped  = character == '\\';
                inString = character != '"';
            } else if (character == '"') {
                inString = true;
            } else if (character == opening) {
                depth++;
            } else if (character == closing && --depth == 0) {
                return at;
            }
        }
        return -1;
    }

    /**
     * The first complete JSON object or array anywhere in a fragment.
     *
     * <p>For a notation that puts its arguments inside a fenced code block, where the JSON begins
     * after a marker whose length is not fixed.</p>
     *
     * @param text the fragment to search
     * @return the JSON value's text, or {@code null} when it holds none
     */
    static String firstValueIn(String text) {
        if (text == null) {
            return null;
        }
        for (int at = 0; at < text.length(); at++) {
            char character = text.charAt(at);
            if (character == '{' || character == '[') {
                return valueAt(text, at);
            }
        }
        return null;
    }

    /**
     * Reads JSON text as an object.
     *
     * @param json the text to read; may be {@code null}
     * @return its fields, or empty when it is not a JSON object
     */
    static Optional<Map<String, Object>> objectIn(String json) {
        return asObject(valueIn(json));
    }

    /**
     * Reads JSON text as a value of any shape.
     *
     * @param json the text to read
     * @return the value, or {@code null} when the text is not JSON
     */
    static Object valueIn(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return MAPPER.readValue(json, Object.class);
        } catch (JsonProcessingException notJson) {
            return null;
        }
    }

    /**
     * A parsed value as a string-keyed map, when it is one.
     *
     * <p>Empty rather than an empty map when the value is not an object, because an object with no
     * fields is a real answer: a call that takes no arguments. A caller trying the next spelling of
     * a field has to be able to tell the two apart.</p>
     *
     * @param value a value read from JSON; may be {@code null}
     * @return its entries with string keys, or empty when it is not a map
     */
    static Optional<Map<String, Object>> asObject(Object value) {
        if (!(value instanceof Map<?, ?> map)) {
            return Optional.empty();
        }
        Map<String, Object> fields = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (entry.getKey() != null) {
                fields.put(String.valueOf(entry.getKey()), entry.getValue());
            }
        }
        return Optional.of(fields);
    }

    /**
     * Writes a value as JSON text.
     *
     * @param value the value to write
     * @return its JSON form
     * @throws IllegalArgumentException when the value cannot be written as JSON
     */
    static String written(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException notWritable) {
            throw new IllegalArgumentException("value cannot be written as JSON", notWritable);
        }
    }
}
