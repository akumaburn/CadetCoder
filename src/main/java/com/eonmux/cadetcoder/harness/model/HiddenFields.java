package com.eonmux.cadetcoder.harness.model;

import com.eonmux.cadetcoder.harness.Json;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The fields of a state that a model says one observation cannot recover.
 *
 * @param names which fields they are
 */
record HiddenFields(Set<String> names) {

    HiddenFields {
        names = Set.copyOf(names);
    }

    /**
     * A freshly grounded state, with what only the state before it knew carried across.
     *
     * @param fresh      what the observation grounds to
     * @param remembered the state before; may be {@code null}
     * @return the state with its hidden fields restored, or {@code fresh} when there are none to
     *         restore
     */
    Object carriedInto(Object fresh, Object remembered) {
        if (names.isEmpty() || !(fresh instanceof Map<?, ?> grounded)
            || !(remembered instanceof Map<?, ?> before)) {
            return fresh;
        }
        Map<String, Object> carried = new LinkedHashMap<>();
        grounded.forEach((name, value) -> carried.put(String.valueOf(name), value));
        for (String name : names) {
            if (before.containsKey(name)) {
                carried.put(name, before.get(name));
            }
        }
        return carried;
    }

    /**
     * A state's identity with these fields left out.
     *
     * @param state where the world is
     * @return its observable identity, in canonical form
     */
    String observableKey(Object state) {
        if (names.isEmpty() || !(state instanceof Map<?, ?> whole)) {
            return Json.canonical(state);
        }
        Map<String, Object> visible = new LinkedHashMap<>();
        whole.forEach((name, value) -> {
            if (!names.contains(String.valueOf(name))) {
                visible.put(String.valueOf(name), value);
            }
        });
        return Json.canonical(visible);
    }
}
