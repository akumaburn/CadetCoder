package com.eonmux.cadetcoder.harness.model;

import com.eonmux.cadetcoder.harness.Json;
import com.eonmux.cadetcoder.harness.model.lang.Coverage;
import com.eonmux.cadetcoder.harness.model.lang.Interpreter;
import com.eonmux.cadetcoder.harness.model.lang.ModelRuntimeException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Puts a model's functions to its interpreter, and turns a function that fails into a model that
 * failed.
 *
 * <p>Not safe for use by more than one thread: the interpreter it holds accumulates coverage with
 * every call.</p>
 */
final class ModelCalls {

    private final Interpreter interpreter;

    ModelCalls(Interpreter interpreter) {
        this.interpreter = interpreter;
    }

    /** Which of the model's rules have been exercised so far. */
    Coverage coverage() {
        return interpreter.coverage();
    }

    /**
     * Asks one of the model's functions.
     *
     * @param function which function
     * @param values   what it is handed, any of which may be {@code null}
     * @return what it answered
     * @throws ModelException if it fails
     */
    Object invoke(String function, Object... values) {
        try {
            return interpreter.call(function, arguments(values));
        } catch (ModelRuntimeException failure) {
            throw new ModelException(function + " failed: " + failure.getMessage(), failure);
        }
    }

    /**
     * Asks one of the model's functions what an observation means.
     *
     * @param function which function
     * @param values   what it is handed, any of which may be {@code null}
     * @return what it answered
     * @throws GroundingException if it fails, for any reason at all
     */
    Object ground(String function, Object... values) {
        try {
            return invoke(function, values);
        } catch (ModelException failure) {
            throw new GroundingException(failure.getMessage(), failure);
        }
    }

    /**
     * An answer as it is quoted back in a complaint about it.
     *
     * @param value what a function answered
     * @return the answer in canonical form, or "nothing"
     */
    static String describe(Object value) {
        return value == null ? "nothing" : Json.canonical(value);
    }

    /** {@code List.of} refuses a null, and a model may legitimately be handed one. */
    private static List<Object> arguments(Object... values) {
        List<Object> arguments = new ArrayList<>(values.length);
        Collections.addAll(arguments, values);
        return arguments;
    }
}
