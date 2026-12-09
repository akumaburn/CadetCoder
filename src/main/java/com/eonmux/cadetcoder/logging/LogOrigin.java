package com.eonmux.cadetcoder.logging;

/**
 * Where a log line came from: the thread that logged it and the code that made the call.
 *
 * <p>Captured on the logging thread, at the moment of the call, because the writer thread that
 * later puts the line in a file has none of it: its own name would stand in for the caller's, and
 * its stack would lead back to the queue instead of to the call.</p>
 *
 * @param threadName    the name of the thread that logged
 * @param threadId      that thread's id
 * @param invokingClass the first frame outside the logging machinery, as {@code class.method:line},
 *                      or {@code Unknown} when there is none
 */
record LogOrigin(String threadName, long threadId, String invokingClass) {

    /** Frames that describe the logging machinery rather than the code that used it. */
    private static final String LOGGING_PACKAGE = "com.eonmux.cadetcoder.logging.";

    private static final String UNKNOWN = "Unknown";

    /**
     * Describes the calling thread and the code on it that logged.
     *
     * @return the origin of a line being logged now
     */
    static LogOrigin ofCurrentThread() {
        Thread current = Thread.currentThread();
        return new LogOrigin(current.getName(), current.getId(), invokingClassName(current));
    }

    /**
     * The first stack frame outside the logging machinery: the code that actually logged.
     *
     * <p>Found by filtering rather than by counting frames. A fixed start index encodes the exact
     * call depth of one call site, so any refactoring of the logger silently starts attributing
     * lines to the wrong class -- or to {@code Unknown}, which is worse, because a log line whose
     * origin is wrong is read as fact.</p>
     */
    private static String invokingClassName(Thread current) {
        for (StackTraceElement frame : current.getStackTrace()) {
            if (isCaller(frame.getClassName())) {
                return frame.getClassName() + "." + frame.getMethodName() + ":"
                       + frame.getLineNumber();
            }
        }
        return UNKNOWN;
    }

    private static boolean isCaller(String className) {
        return !className.startsWith(LOGGING_PACKAGE)
               && !"java.lang.Thread".equals(className)
               && !className.startsWith("java.util.concurrent.");
    }
}
