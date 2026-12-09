package com.eonmux.cadetcoder.commands;

import java.lang.reflect.InvocationTargetException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What kind of failure an exception thrown by an action is, for the loop to act on.
 *
 * <p>The kind matters because the loop acts on it: a file that is not there can be looked for, a
 * refused one cannot. Classifying from the exception type rather than its message means a reworded
 * message cannot change what happens next.</p>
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
    private static final Map<Class<? extends Exception>, ActionFailureKind> BY_TYPE = byType();

    private static Map<Class<? extends Exception>, ActionFailureKind> byType() {
        Map<Class<? extends Exception>, ActionFailureKind> kinds = new LinkedHashMap<>();
        kinds.put(java.io.FileNotFoundException.class,
                  new ActionFailureKind(ActionOutcome.FILE_NOT_FOUND, "file_not_found"));
        kinds.put(java.nio.file.AccessDeniedException.class,
                  new ActionFailureKind(ActionOutcome.PERMISSION, "access_denied"));
        kinds.put(SecurityException.class,
                  new ActionFailureKind(ActionOutcome.SECURITY, "security_violation"));
        kinds.put(IllegalArgumentException.class,
                  new ActionFailureKind(ActionOutcome.VALIDATION, "invalid_arguments"));
        kinds.put(java.io.IOException.class,
                  new ActionFailureKind(ActionOutcome.EXECUTION, "io_error"));
        kinds.put(java.util.concurrent.TimeoutException.class,
                  new ActionFailureKind(ActionOutcome.EXECUTION, "timeout"));
        kinds.put(UnsupportedOperationException.class,
                  new ActionFailureKind(ActionOutcome.EXECUTION, "unsupported_operation"));
        kinds.put(java.text.ParseException.class,
                  new ActionFailureKind(ActionOutcome.SYNTAX, "parse_error"));
        return Collections.unmodifiableMap(kinds);
    }

    /**
     * The kind of failure an exception is.
     *
     * @param thrown what the action threw
     * @return its kind; {@link #UNNAMED} when nothing here names it
     */
    static ActionFailureKind of(Exception thrown) {
        if (thrown instanceof InvocationTargetException && thrown.getCause() != null) {
            // Reflection hides the real failure, so the cause is what names this one.
            return new ActionFailureKind(ActionOutcome.EXECUTION,
                    "invocation_error_" + thrown.getCause().getClass().getSimpleName());
        }
        for (Map.Entry<Class<? extends Exception>, ActionFailureKind> kind : BY_TYPE.entrySet()) {
            if (kind.getKey().isInstance(thrown)) {
                return kind.getValue();
            }
        }
        return UNNAMED;
    }
}
