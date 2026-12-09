package com.eonmux.cadetcoder.config;

/**
 * The {@code logging} section of {@code config.json}.
 *
 * <p>Not thread-safe; see {@link Configuration}.</p>
 */
public final class LoggingConfig {

    /** Where the log is written when nobody has said otherwise, relative to the base directory. */
    private static final String DEFAULT_LOG_FILE = "logs/cadet.log";

    /** Fewest rotation slots that leave somewhere to write, and the smallest usable slot. */
    private static final int MIN_LOG_FILES   = 1;
    private static final int MIN_LOG_SIZE_MB = 1;

    private String  level                 = "INFO"; // DEBUG, INFO, WARN, ERROR
    private String  logFile               = DEFAULT_LOG_FILE; // Relative to base directory
    private boolean consoleLoggingEnabled = true;
    private int     maxLogFiles           = 5;
    private int     maxLogSize            = 10; // MB
    private boolean debugEnabled          = false; // Enable detailed debug logging
    private boolean sessionLoggingEnabled = true; // Enable per-session logging
    private boolean structuredLogging     = true; // Enable JSON structured logging
    private int     maxSessionLogSize     = 50; // MB per session log
    private int     maxSessionLogs        = 20; // Max number of session logs to keep

    public String getLevel() {
        return level;
    }

    public void setLevel(String level) {
        this.level = level;
    }

    public String getLogFile() {
        return logFile;
    }

    /**
     * @param logFile where the log is written; a leading {@code ~} means the home directory,
     *                and blank means the default location. Never null: {@code ConfigStore}
     *                resolves this path while creating the directory tree, before anything has
     *                a chance to report a problem, so a null here ended every invocation.
     */
    public void setLogFile(String logFile) {
        this.logFile = SettingCorrections.pathOrShipped(logFile, DEFAULT_LOG_FILE);
    }

    public boolean isConsoleLoggingEnabled() {
        return consoleLoggingEnabled;
    }

    public void setConsoleLoggingEnabled(boolean consoleLoggingEnabled) {
        this.consoleLoggingEnabled = consoleLoggingEnabled;
    }

    public int getMaxLogFiles() {
        return maxLogFiles;
    }

    /** @param maxLogFiles rotation slots to keep; at least one, or there is nowhere to write */
    public void setMaxLogFiles(int maxLogFiles) {
        this.maxLogFiles = SettingCorrections.atLeast(maxLogFiles, MIN_LOG_FILES);
    }

    public int getMaxLogSize() {
        return maxLogSize;
    }

    /**
     * @param maxLogSize megabytes one rotation slot may reach; at least one, since a slot with
     *                   no room in it is full the moment it is opened and rotates for ever
     */
    public void setMaxLogSize(int maxLogSize) {
        this.maxLogSize = SettingCorrections.atLeast(maxLogSize, MIN_LOG_SIZE_MB);
    }

    public boolean isDebugEnabled() {
        return debugEnabled;
    }

    public void setDebugEnabled(boolean debugEnabled) {
        this.debugEnabled = debugEnabled;
    }

    public boolean isSessionLoggingEnabled() {
        return sessionLoggingEnabled;
    }

    public void setSessionLoggingEnabled(boolean sessionLoggingEnabled) {
        this.sessionLoggingEnabled = sessionLoggingEnabled;
    }

    public boolean isStructuredLogging() {
        return structuredLogging;
    }

    public void setStructuredLogging(boolean structuredLogging) {
        this.structuredLogging = structuredLogging;
    }

    public int getMaxSessionLogSize() {
        return maxSessionLogSize;
    }

    public void setMaxSessionLogSize(int maxSessionLogSize) {
        this.maxSessionLogSize = maxSessionLogSize;
    }

    public int getMaxSessionLogs() {
        return maxSessionLogs;
    }

    public void setMaxSessionLogs(int maxSessionLogs) {
        this.maxSessionLogs = maxSessionLogs;
    }
}
