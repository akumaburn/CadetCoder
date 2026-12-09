package com.eonmux.cadetcoder.logging;

import com.eonmux.cadetcoder.config.LoggingConfig;

/**
 * What the configuration asks of the session log, with the defaults filled in.
 *
 * <p>{@code logging.structuredLogging} and {@code logging.maxSessionLogSize} both existed, were
 * documented and were settable, and neither was read anywhere: the JSON copy was written whether
 * or not it was asked for, and a session log grew without bound beside a setting that said it had
 * one. They are read here, with the two settings that were already obeyed.</p>
 *
 * @param enabled        whether a session log is kept at all
 * @param structured     whether the JSON copy is written beside the readable log
 * @param maxBytes       the bound on each of a session's log files
 * @param maxSessionLogs how many sessions' logs are kept; at least one
 */
record SessionLogSettings(boolean enabled, boolean structured, long maxBytes, int maxSessionLogs) {

    /** Matches {@code LoggingConfig}'s own default, for when no config is readable. */
    private static final int DEFAULT_MAX_SESSION_LOG_MB = 50;

    /** Fallback retention when the logging configuration is unavailable. */
    private static final int DEFAULT_MAX_SESSION_LOGS = 20;

    /**
     * Reads the settings from the logging section.
     *
     * @param logging the logging settings, possibly {@code null}, which means every default
     * @return the settings
     */
    static SessionLogSettings from(LoggingConfig logging) {
        if (logging == null) {
            return new SessionLogSettings(true, true, megabytes(DEFAULT_MAX_SESSION_LOG_MB),
                                          DEFAULT_MAX_SESSION_LOGS);
        }
        int sizeMb = logging.getMaxSessionLogSize() <= 0
                     ? DEFAULT_MAX_SESSION_LOG_MB
                     : logging.getMaxSessionLogSize();
        int kept   = logging.getMaxSessionLogs() > 0
                     ? logging.getMaxSessionLogs()
                     : DEFAULT_MAX_SESSION_LOGS;
        return new SessionLogSettings(logging.isSessionLoggingEnabled(), logging.isStructuredLogging(),
                                      megabytes(sizeMb), kept);
    }

    private static long megabytes(int count) {
        return count * 1024L * 1024L;
    }
}
