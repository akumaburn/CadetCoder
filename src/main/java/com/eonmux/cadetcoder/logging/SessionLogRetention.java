package com.eonmux.cadetcoder.logging;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Keeps the session log directory to a bounded number of runs.
 *
 * <p>Each run contributes a {@code .log} and a {@code .json} file, which are kept or removed
 * together. Runs that held a conversation are kept ahead of runs that only ran commands, such as
 * {@code cadet ls}: the limit counts runs, and otherwise twenty such commands would delete the log
 * of every conversation before them.</p>
 *
 * <p>Stateless.</p>
 */
final class SessionLogRetention {

    /** How much of the end of a log is read to find how the run ended. */
    private static final int LOG_TAIL_BYTES = 4096;

    private SessionLogRetention() {
    }

    /**
     * Deletes the oldest session logs so that at most {@code maxSessionLogs} log sets remain.
     * Deletion failures are reported and skipped.
     *
     * @param sessionLogsDir directory holding the session logs
     * @param maxSessionLogs number of session log sets to keep
     * @param inUse          the files of the session being written now, which are never removed
     */
    static void prune(Path sessionLogsDir, int maxSessionLogs, Set<Path> inUse) {
        List<Path> logs = listLogs(sessionLogsDir);
        if (logs.size() <= maxSessionLogs) {
            return;
        }
        for (Path stale : keptFirst(logs).subList(maxSessionLogs, logs.size())) {
            if (inUse.contains(stale)) {
                continue;
            }
            delete(stale, inUse);
            delete(siblingWithExtension(stale, ".json"), inUse);
        }
    }

    /** @return the readable logs in the directory; empty when it cannot be listed */
    private static List<Path> listLogs(Path sessionLogsDir) {
        List<Path> logs = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(sessionLogsDir, "*.log")) {
            for (Path entry : entries) {
                if (Files.isRegularFile(entry)) {
                    logs.add(entry);
                }
            }
        } catch (IOException e) {
            StandardError.printLine("Failed to list session logs for pruning: " + e.getMessage());
            return List.of();
        }
        return logs;
    }

    /**
     * Orders logs by how much they are worth keeping: runs that held a conversation first, then
     * runs that only ran commands; newest first within each. The file name carries the session id
     * and start timestamp, which keeps the ordering deterministic when modification times collide.
     *
     * @param logs the logs to order
     * @return a new list, most worth keeping first
     */
    private static List<Path> keptFirst(List<Path> logs) {
        Map<Path, Boolean> commandsOnly = new HashMap<>();
        for (Path log : logs) {
            commandsOnly.put(log, onlyRanCommands(log));
        }
        List<Path> ordered = new ArrayList<>(logs);
        ordered.sort(Comparator.comparing((Path log) -> commandsOnly.get(log))
                               .thenComparing(Comparator.comparingLong(SessionLogRetention::lastModifiedOrZero)
                                                        .reversed())
                               .thenComparing(path -> path.getFileName().toString(), Comparator.reverseOrder()));
        return ordered;
    }

    /**
     * @param path the file to inspect
     * @return the modification time, or {@code 0} when it cannot be read
     */
    private static long lastModifiedOrZero(Path path) {
        try {
            return Files.getLastModifiedTime(path).toMillis();
        } catch (IOException | SecurityException e) {
            return 0L;
        }
    }

    /**
     * @param path      a session log file
     * @param extension the replacement extension, including the leading dot
     * @return the sibling path carrying the given extension
     */
    private static Path siblingWithExtension(Path path, String extension) {
        String name = path.getFileName().toString();
        int dot = name.lastIndexOf('.');
        String stem = dot < 0 ? name : name.substring(0, dot);
        return path.resolveSibling(stem + extension);
    }

    /**
     * Deletes a file, reporting any failure so that pruning cannot break the run.
     *
     * @param path  the file to delete
     * @param inUse files that are left alone
     */
    private static void delete(Path path, Set<Path> inUse) {
        if (inUse.contains(path)) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException | SecurityException e) {
            StandardError.printLine("Failed to prune session log " + path.getFileName() + ": " + e.getMessage());
        }
    }

    /**
     * @param log a run's text log
     * @return whether the run's last line says it held no conversation. A log that does not end
     *         that way, from an earlier build or from a run still going, counts as a conversation.
     */
    private static boolean onlyRanCommands(Path log) {
        try (RandomAccessFile file = new RandomAccessFile(log.toFile(), "r")) {
            long   from = Math.max(0, file.length() - LOG_TAIL_BYTES);
            byte[] tail = new byte[(int) (file.length() - from)];
            file.seek(from);
            file.readFully(tail);
            return new String(tail, StandardCharsets.UTF_8).contains(SessionLogger.SESSION_ENDED_COMMANDS_ONLY);
        } catch (IOException | SecurityException unreadable) {
            return false;
        }
    }
}
