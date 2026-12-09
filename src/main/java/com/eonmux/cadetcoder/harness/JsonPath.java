package com.eonmux.cadetcoder.harness;

import java.util.List;
import java.util.Map;

/**
 * Follows a dotted path such as {@code hud.score} or {@code grid.3.4} into a plain value.
 *
 * <p>A part names a key of an object, or the index of a list element. The walk reports a path that
 * does not resolve as a {@link Lookup} that names the reason, so a caller that only asks whether a
 * path exists does not have to provoke and catch an exception to find out.</p>
 *
 * <p>Stateless, and so safe to use from any thread.</p>
 */
final class JsonPath {

    private JsonPath() {
    }

    /**
     * What a path named inside a value, or why it named nothing.
     *
     * @param value   what the path names; meaningful only when {@code failure} is {@code null}
     * @param failure why the path does not resolve, or {@code null} when it does
     */
    record Lookup(Object value, String failure) {

        static Lookup found(Object value) {
            return new Lookup(value, null);
        }

        static Lookup missing(String failure) {
            return new Lookup(null, failure);
        }

        /** Whether the path resolved. */
        boolean resolved() {
            return failure == null;
        }
    }

    /**
     * Walks a path into a value.
     *
     * @param value the value to look inside
     * @param path  the path; {@code null} or empty selects the value itself
     * @return what the path names, or why it names nothing
     */
    static Lookup lookUp(Object value, String path) {
        if (path == null || path.isEmpty()) {
            return Lookup.found(value);
        }
        Object current = value;
        for (String part : path.split("\\.")) {
            Lookup next = step(current, part, path);
            if (!next.resolved()) {
                return next;
            }
            current = next.value();
        }
        return Lookup.found(current);
    }

    private static Lookup step(Object current, String part, String path) {
        if (current instanceof Map<?, ?> map && map.containsKey(part)) {
            return Lookup.found(map.get(part));
        }
        if (current instanceof List<?> list) {
            return element(list, part, path);
        }
        return Lookup.missing("no such path: " + path);
    }

    private static Lookup element(List<?> list, String part, String path) {
        Integer index = index(part);
        if (index == null) {
            return Lookup.missing("no such path: " + path);
        }
        if (index < 0 || index >= list.size()) {
            return Lookup.missing("no such element: " + path);
        }
        return Lookup.found(list.get(index));
    }

    /** The part as a list index, or {@code null} when it is not a whole number. */
    private static Integer index(String part) {
        try {
            return Integer.parseInt(part);
        } catch (NumberFormatException notANumber) {
            return null;
        }
    }
}
