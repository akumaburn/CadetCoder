package com.eonmux.cadetcoder.commands;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What kind of failure an action came to, for the loop to act on, and the kind an unchecked
 * exception thrown by an action is.
 *
 * <p>The kind matters because the loop acts on it: an argument that was wrong can be corrected, a
 * refused one cannot. Classifying from the exception type rather than its message means a reworded
 * message cannot change what happens next. Only unchecked exceptions reach here: a command reports
 * its own checked failures, and {@link ActionRun} catches what escapes as a
 * {@link RuntimeException}.</p>
 *
 * <p>Immutable, so thread-safe.</p>
 *
 * @param errorType    which kind of failure, from {@link ActionOutcome}'s vocabulary
 * @param errorDetails what specifically went wrong, for recovery to read
 */
record ActionFailureKind(String errorType, String errorDetails) {

    /** The kind of anything none of the types below names. */
    static final ActionFailureKind UNNAMED = new ActionFailureKind(ActionOutcome.UNKNOWN, "exception");

    /**
     * The kinds by exception type, most specific first: the first type an exception is an instance
     * of decides its kind, so a subtype has to come before the type it extends.
     */
    private static final Map<Class<? extends RuntimeException>, ActionFailureKind> BY_TYPE = byType();

    private static Map<Class<? extends RuntimeException>, ActionFailureKind> byType() {
        Map<Class<? extends RuntimeException>, ActionFailureKind> kinds = new LinkedHashMap<>();
        kinds.put(SecurityException.class,
                  new ActionFailureKind(ActionOutcome.SECURITY, "security_violation"));
        kinds.put(IllegalArgumentException.class,
                  new ActionFailureKind(ActionOutcome.VALIDATION, "invalid_arguments"));
        kinds.put(UnsupportedOperationException.class,
                  new ActionFailureKind(ActionOutcome.EXECUTION, "unsupported_operation"));
        return Collections.unmodifiableMap(kinds);
    }

    /**
     * The kind of failure an exception is.
     *
     * @param thrown what the action threw
     * @return its kind; {@link #UNNAMED} when nothing here names it
     */
    static ActionFailureKind of(RuntimeException thrown) {
        for (Map.Entry<Class<? extends RuntimeException>, ActionFailureKind> kind : BY_TYPE.entrySet()) {
            if (kind.getKey().isInstance(thrown)) {
                return kind.getValue();
            }
        }
        return UNNAMED;
    }
}
