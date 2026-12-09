package com.eonmux.cadetcoder.util;

import java.nio.file.AccessDeniedException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.util.ConcurrentModificationException;
import java.util.List;
import java.util.Map;

/**
 * The reason a failure gives, worded for the person who reads it.
 *
 * <p>A Java class name tells the person nothing they can act on, so it never appears here; the
 * type and the stack trace belong in the debug log, which the caller writes. Three shapes of
 * failure would otherwise put one in front of them, and each is answered here:</p>
 *
 * <ul>
 *   <li>A wrapper made from its cause alone -- {@code new RuntimeException(cause)},
 *       {@link java.io.UncheckedIOException}, {@link java.util.concurrent.CompletionException},
 *       {@link java.util.concurrent.ExecutionException} -- carries {@code cause.toString()} as its
 *       message, which starts with the cause's class name. Its reason is its cause's, so the
 *       cause is read instead, down to the first failure that says something of its own.</li>
 *   <li>A programming defect -- a {@link NullPointerException}, a {@link ClassCastException}, an
 *       index out of bounds, a failed assertion, a class that will not link -- has a message
 *       written for whoever fixes the code, often naming types and methods. The person can do
 *       nothing with it, so it is called an internal error, which is what it is. A resource the
 *       machine ran out of, such as memory or threads, is not a defect and keeps its reason.</li>
 *   <li>A file-system failure that names only its path reads as a bare path; it is given the few
 *       words that say what is wrong with that path.</li>
 * </ul>
 *
 * <p>A failure that carries no message at all is an internal error too.</p>
 *
 * <p>Thread-safe: it holds no state.</p>
 */
public final class FailureReason {

    /** What a failure is called when it has no reason the person can act on. */
    static final String INTERNAL_ERROR =
            "an internal error (the details go to the debug log when --debug is on)";

    /** How far a chain of causes is followed before the failure in hand is taken as it is. */
    private static final int MOST_CAUSES = 16;

    /** The runtime failures that only ever mean the code is wrong. */
    private static final List<Class<? extends Throwable>> DEFECTS = List.of(
            NullPointerException.class, ClassCastException.class,
            IndexOutOfBoundsException.class, ArithmeticException.class,
            ArrayStoreException.class, NegativeArraySizeException.class,
            IllegalMonitorStateException.class, ConcurrentModificationException.class,
            AssertionError.class, LinkageError.class);

    /** What is wrong with the path a file-system failure names when it says nothing else. */
    private static final Map<Class<? extends FileSystemException>, String> PATH_FAILURES = Map.of(
            NoSuchFileException.class, "%s does not exist",
            AccessDeniedException.class, "permission to %s was denied",
            FileAlreadyExistsException.class, "%s already exists",
            DirectoryNotEmptyException.class, "%s is not empty",
            NotDirectoryException.class, "%s is not a directory");

    private FailureReason() {
    }

    /**
     * @param failure what went wrong
     * @return its reason, trimmed, or {@link #INTERNAL_ERROR} when it has none the person can use
     */
    public static String of(Throwable failure) {
        Throwable reasoned = ownReason(failure);
        if (reasoned == null || isDefect(reasoned)) {
            return INTERNAL_ERROR;
        }
        String message = reasoned.getMessage();
        if (message == null || message.isBlank()) {
            return INTERNAL_ERROR;
        }
        return reasoned instanceof FileSystemException onPath ? onAPath(onPath, message.trim())
                                                               : message.trim();
    }

    /**
     * The first failure along the chain of causes that says something of its own: past every
     * wrapper whose message is empty or is only its cause's {@code toString()}.
     */
    private static Throwable ownReason(Throwable failure) {
        Throwable at = failure;
        for (int depth = 0; at != null && depth < MOST_CAUSES; depth++) {
            Throwable cause = at.getCause();
            if (cause == null || cause == at || !onlyWraps(at, cause)) {
                return at;
            }
            at = cause;
        }
        return at;
    }

    /** Whether a failure's message says nothing its cause does not already say. */
    private static boolean onlyWraps(Throwable wrapper, Throwable cause) {
        String message = wrapper.getMessage();
        return message == null || message.isBlank() || message.equals(cause.toString());
    }

    private static boolean isDefect(Throwable failure) {
        for (Class<? extends Throwable> defect : DEFECTS) {
            if (defect.isInstance(failure)) {
                return true;
            }
        }
        return false;
    }

    /** A file-system failure's message, with the words a bare path leaves out. */
    private static String onAPath(FileSystemException failure, String message) {
        if (failure.getReason() != null || failure.getOtherFile() != null) {
            return message;
        }
        String wording = PATH_FAILURES.get(failure.getClass());
        return String.format(wording != null ? wording : "the file system refused %s", message);
    }
}
