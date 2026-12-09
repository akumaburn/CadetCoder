package com.eonmux.cadetcoder.logging;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Session logs written by earlier versions into the session-state directory, and their move into
 * the log sub-directory.
 *
 * <p>There a log and a session-state document are both plain {@code .json} files with incompatible
 * schemas, which breaks session restore. Only this logger's own artefacts are moved:
 * {@code .log} files, and {@code .json} files whose leading bytes carry the {@code logType} marker
 * that session-state documents never contain. Every move is individually failure tolerant so that
 * a single unreadable or locked file cannot stop start-up.</p>
 *
 * <p>Stateless.</p>
 */
final class LegacySessionLogs {

    /** Marker field that identifies a structured session log document. */
    static final String LOG_TYPE_FIELD = "logType";

    /** Number of bytes inspected when deciding whether a legacy JSON file is a session log. */
    private static final int LOG_TYPE_PROBE_BYTES = 512;

    private LegacySessionLogs() {
    }

    /**
     * Relocates session logs written by earlier versions from the session-state directory into
     * the dedicated log sub-directory. Failures are reported and skipped.
     *
     * @param sessionsDir    directory shared with the session-state archives
     * @param sessionLogsDir destination directory for session logs
     */
    static void moveInto(Path sessionsDir, Path sessionLogsDir) {
        if (!Files.isDirectory(sessionsDir)) {
            return;
        }
        List<Path> legacyLogs = find(sessionsDir);
        if (legacyLogs.isEmpty() || !directoryExists(sessionLogsDir)) {
            return;
        }
        for (Path legacyLog : legacyLogs) {
            move(legacyLog, sessionLogsDir.resolve(legacyLog.getFileName().toString()));
        }
    }

    /** @return this logger's artefacts in the directory; empty when it cannot be listed */
    private static List<Path> find(Path sessionsDir) {
        List<Path> legacyLogs = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(sessionsDir)) {
            for (Path entry : entries) {
                if (Files.isRegularFile(entry) && isSessionLogArtefact(entry)) {
                    legacyLogs.add(entry);
                }
            }
        } catch (IOException e) {
            StandardError.printLine("Failed to scan for legacy session logs: " + e.getMessage());
            return List.of();
        }
        return legacyLogs;
    }

    /** @return whether the directory exists, having been created if it did not */
    private static boolean directoryExists(Path sessionLogsDir) {
        try {
            if (!Files.exists(sessionLogsDir)) {
                Files.createDirectories(sessionLogsDir);
            }
            return true;
        } catch (IOException e) {
            StandardError.printLine("Failed to create session log directory: " + e.getMessage());
            return false;
        }
    }

    private static void move(Path legacyLog, Path target) {
        try {
            if (Files.exists(target)) {
                // A log with this name was already migrated; drop the stale duplicate
                // rather than leaving it where it breaks session listing.
                Files.deleteIfExists(legacyLog);
            } else {
                Files.move(legacyLog, target);
            }
        } catch (IOException | SecurityException e) {
            StandardError.printLine("Failed to migrate legacy session log " + legacyLog.getFileName()
                                 + ": " + e.getMessage());
        }
    }

    /**
     * Determines whether a file in the sessions directory was produced by this logger.
     *
     * @param file the candidate file
     * @return {@code true} for a human-readable session log or a structured session log
     */
    private static boolean isSessionLogArtefact(Path file) {
        String name = file.getFileName().toString();
        if (name.endsWith(".log")) {
            return true;
        }
        if (!name.endsWith(".json")) {
            return false;
        }
        try (Reader reader = new InputStreamReader(Files.newInputStream(file), StandardCharsets.UTF_8)) {
            char[] probe = new char[LOG_TYPE_PROBE_BYTES];
            int read = reader.read(probe);
            if (read <= 0) {
                return false;
            }
            return new String(probe, 0, read).contains("\"" + LOG_TYPE_FIELD + "\"");
        } catch (IOException | SecurityException e) {
            // Unreadable: leave it untouched rather than guessing.
            return false;
        }
    }
}
