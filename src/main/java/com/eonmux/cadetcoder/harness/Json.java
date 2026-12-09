package com.eonmux.cadetcoder.harness;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The one shape a value takes anywhere in the harness, and the one way it is written down.
 *
 * <h2>Why everything is a plain Java value</h2>
 *
 * <p>Observations, actions, model states and predictions all cross the same three boundaries: they
 * are stored in the ledger, hashed into a chain, and handed to a world model written in the model
 * language. A single representation -- {@link Map}, {@link List}, {@link String}, {@link Number},
 * {@link Boolean} and {@code null}, which is exactly what JSON can carry -- means none of those
 * boundaries needs a conversion, and a value that survives one of them survives all three.</p>
 *
 * <h2>Why the serialisation is canonical</h2>
 *
 * <p>The ledger is a hash chain and a model is addressed by the hash of its source, so "the same
 * value" has to produce the same bytes every time it is written. Object keys are therefore sorted
 * and there is no insignificant whitespace. Numbers are normalised for the same reason: the model
 * language computes in {@code double}, so {@code 0.5 + 0.5} and the literal {@code 1} are the same
 * value and must not hash differently.</p>
 */
public final class Json {

    /** Jackson is used only at the edges: text in, plain values out, and back. */
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final TypeReference<Object> ANY = new TypeReference<>() {
    };

    private Json() {
    }

    /**
     * Reads JSON text as plain values.
     *
     * @param text the JSON document
     * @return the value it denotes
     * @throws IllegalArgumentException if the text is not JSON
     */
    public static Object parse(String text) {
        try {
            return MAPPER.readValue(text, ANY);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("not JSON: " + e.getMessage(), e);
        }
    }

    /**
     * Writes a value in the one form the harness hashes and compares.
     *
     * @param value any plain value
     * @return its canonical JSON text
     */
    public static String canonical(Object value) {
        return CanonicalJson.of(value);
    }

    /**
     * Writes a value the way a person reads it: text as itself, anything else as canonical JSON.
     *
     * <p>Canonical form is what the harness compares; this is what it shows. Quoting and escaping a
     * command's output before searching it for a phrase would make every constraint about a build
     * log wrong for a reason that has nothing to do with the build.</p>
     *
     * @param value any plain value
     * @return its readable form
     */
    public static String readable(Object value) {
        return value instanceof String text ? text : canonical(value);
    }

    /**
     * The leading hex characters of the SHA-256 of a value's canonical form.
     *
     * @param value  the value to identify
     * @param length how many hex characters to keep
     * @return the truncated digest
     */
    public static String digest(Object value, int length) {
        return digestOfText(canonical(value), length);
    }

    /**
     * The leading hex characters of the SHA-256 of text.
     *
     * @param text   the text to identify
     * @param length how many hex characters to keep
     * @return the truncated digest
     */
    public static String digestOfText(String text, int length) {
        try {
            byte[]        bytes = MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex   = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.substring(0, Math.min(length, hex.length()));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by the platform", e);
        }
    }

    /** Whether two values are the same value, by the definition the ledger and the model share. */
    public static boolean equal(Object a, Object b) {
        return canonical(a).equals(canonical(b));
    }

    /**
     * A value that shares nothing with the original.
     *
     * <p>The model language hands a state to {@code step} by reference so that a mutation can be
     * detected rather than hidden; every caller that must not be affected by one copies first.</p>
     *
     * @param value the value to copy
     * @return an independent copy
     */
    public static Object deepCopy(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((k, v) -> copy.put((String) k, deepCopy(v)));
            return copy;
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>();
            for (Object element : list) {
                copy.add(deepCopy(element));
            }
            return copy;
        }
        return value;
    }

    /**
     * A value nothing can change afterwards.
     *
     * <p>Observations and actions are hashed into the ledger chain the moment they are recorded, so
     * a later mutation would leave a record whose contents no longer match its own hash. Copying on
     * every read would hide that; refusing the write reports it. It is also what stops a world model
     * from editing the observation it was asked to explain.</p>
     *
     * @param value the value to freeze
     * @return a deep, unmodifiable copy
     */
    public static Object frozen(Object value) {
        if (value instanceof Map<?, ?> map) {
            return frozenEntries(map);
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>();
            for (Object element : list) {
                copy.add(frozen(element));
            }
            return Collections.unmodifiableList(copy);
        }
        return value;
    }

    /**
     * {@link #frozen} for a value already known to be an object, treating absence as emptiness.
     *
     * @param value the map to freeze; {@code null} becomes an empty map
     * @return a deep, unmodifiable copy
     */
    public static Map<String, Object> frozenMap(Map<?, ?> value) {
        return value == null ? Map.of() : frozenEntries(value);
    }

    private static Map<String, Object> frozenEntries(Map<?, ?> map) {
        Map<String, Object> copy = new LinkedHashMap<>();
        map.forEach((k, v) -> copy.put((String) k, frozen(v)));
        return Collections.unmodifiableMap(copy);
    }

    /**
     * Resolves a dotted path such as {@code hud.score} or {@code grid.3.4}.
     *
     * @param value the value to look inside
     * @param path  the path; empty selects the value itself
     * @return what the path names
     * @throws IllegalArgumentException if the path does not resolve
     */
    public static Object at(Object value, String path) {
        JsonPath.Lookup lookup = JsonPath.lookUp(value, path);
        if (!lookup.resolved()) {
            throw new IllegalArgumentException(lookup.failure());
        }
        return lookup.value();
    }

    /** Whether a path resolves, for callers that want the question rather than the exception. */
    public static boolean has(Object value, String path) {
        return JsonPath.lookUp(value, path).resolved();
    }

    /**
     * The truth value of a value, as the model language reads it.
     *
     * <p>Empty is false -- no string, no list, no object, zero -- which is what a model author
     * writing {@code if (state.errors)} means, and what every language they are likely to have
     * written a model in already does.</p>
     *
     * @param value any value
     * @return whether it counts as true
     */
    public static boolean truthy(Object value) {
        if (value == null) {
            return false;
        }
        if (value instanceof Boolean flag) {
            return flag;
        }
        if (value instanceof Number number) {
            return number.doubleValue() != 0.0;
        }
        if (value instanceof String text) {
            return !text.isEmpty();
        }
        if (value instanceof List<?> list) {
            return !list.isEmpty();
        }
        if (value instanceof Map<?, ?> map) {
            return !map.isEmpty();
        }
        return true;
    }
}
