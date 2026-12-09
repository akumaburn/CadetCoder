package com.eonmux.cadetcoder.logging;

import com.eonmux.cadetcoder.security.SecretRedactor;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * One line of the debug log, captured on the thread that logged it.
 *
 * <p>The exception is held as it was thrown and rendered by whoever writes the line, so a trace
 * costs nothing unless a line carrying one is actually written.</p>
 *
 * @param timestamp when it was logged
 * @param level     how severe it is
 * @param source    the part of the tool it came from
 * @param message   what was said, already masked
 * @param throwable the exception it reports; {@code null} when it reports none
 * @param origin    the thread and the code that logged it
 */
record DebugLogEntry(LocalDateTime timestamp, DebugLogger.Level level, String source,
                     String message, Throwable throwable, LogOrigin origin) {

    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");

    /**
     * Captures a line as of now, on the calling thread.
     *
     * @param level     how severe it is
     * @param source    the part of the tool it came from
     * @param message   what was said, already masked
     * @param throwable the exception it reports; may be {@code null}
     * @return the entry
     */
    static DebugLogEntry capture(DebugLogger.Level level, String source, String message,
                                 Throwable throwable) {
        return new DebugLogEntry(LocalDateTime.now(), level, source, message, throwable,
                                 LogOrigin.ofCurrentThread());
    }

    /**
     * Renders the exception as it may be recorded: the full trace, with credentials masked.
     *
     * @return the stack trace text, ending in a newline; empty when the entry carries none
     */
    String maskedTrace() {
        if (throwable == null) {
            return "";
        }
        StringWriter rendered = new StringWriter();
        throwable.printStackTrace(new PrintWriter(rendered));
        return SecretRedactor.redact(rendered.toString());
    }

    /** @return the line as it appears in the debug log and on the console */
    String format() {
        return String.format("%s [%-5s] [%s:%d] [%s] [%s] %s",
                timestamp.format(DATE_FORMAT),
                level,
                origin.threadName(),
                origin.threadId(),
                source,
                origin.invokingClass(),
                message);
    }
}
