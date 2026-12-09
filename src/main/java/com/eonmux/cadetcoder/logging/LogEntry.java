package com.eonmux.cadetcoder.logging;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * One line destined for the rotating log file, captured on the thread that logged it.
 *
 * <p>Everything here is recorded at construction rather than at write time, because the writer
 * thread has none of it: the timestamp would be the moment the queue drained, the thread name would
 * always be the writer's own, and the stack would lead back to the queue instead of to the call.</p>
 *
 * <p>Immutable.</p>
 */
final class LogEntry {

    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");

    private final LocalDateTime timestamp;
    private final String        level;
    private final LogLevel      severity;
    private final String        loggerName;
    private final String        message;
    private final LogOrigin     origin;

    LogEntry(LocalDateTime timestamp, String level, String loggerName, String message) {
        this.timestamp  = timestamp;
        this.level      = level;
        this.severity   = LogLevel.of(level, LogLevel.INFO);
        this.loggerName = loggerName;
        this.message    = message;
        this.origin     = LogOrigin.ofCurrentThread();
    }

    /** @return how severe this line is, for the configured threshold to compare against */
    LogLevel severity() {
        return severity;
    }

    /** Renders the entry as it appears in the log file. */
    String format() {
        return String.format("%s [%s:%d] %s - %s - [%s] %s",
                timestamp.format(DATE_FORMAT), origin.threadName(), origin.threadId(), level,
                loggerName, origin.invokingClass(), message);
    }
}
