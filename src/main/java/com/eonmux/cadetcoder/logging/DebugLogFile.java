package com.eonmux.cadetcoder.logging;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.config.LoggingConfig;

import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The files one run's debug log is written to, and the bounds they are held to.
 *
 * <p>The limits are {@code logging.maxLogSize} and {@code logging.maxLogFiles} -- the same two every
 * other log in this tool obeys. This one obeyed neither: it rotated at a hardcoded ten megabytes
 * and counted slots upwards for ever, so the log written only when a user has asked for detail was
 * the only one that could fill a disk. They are read once, on the thread that starts the log, and
 * never from the writer thread -- the same rule {@link LogTarget} follows and for the same
 * reason.</p>
 *
 * <p>Thread-safe: every method that touches the open file holds this object's monitor.</p>
 */
final class DebugLogFile {

    /** Matches {@code LoggingConfig}'s own defaults, for when no config is readable. */
    private static final int DEFAULT_MAX_LOG_SIZE_MB = 10;
    private static final int DEFAULT_MAX_LOG_FILES   = 5;

    private static final String RULE = "=".repeat(80);

    private final Path         first;
    private final long         maxBytes;
    private final int          maxFiles;

    /** The rotation slots this run has already written into, so a reused one is replaced. */
    private final Set<Integer> usedSlots = new HashSet<>();

    private PrintWriter writer;
    private long        size;
    private int         slot;

    private DebugLogFile(Path first, long maxBytes, int maxFiles) {
        this.first    = first;
        this.maxBytes = maxBytes;
        this.maxFiles = maxFiles;
    }

    /**
     * Starts this run's debug log in {@code logs/debug} under the base directory, having first
     * cleared out what earlier runs left beyond the file-count limit.
     *
     * @param config the configuration, which names the base directory and the limits
     * @return the open log
     * @throws IOException when the directory or the first file cannot be created
     */
    static DebugLogFile startRun(Configuration config) throws IOException {
        return startRun(Paths.get(config.getBaseDir(), "logs", "debug"), config.getLogging());
    }

    private static DebugLogFile startRun(Path debugDir, LoggingConfig logging) throws IOException {
        if (!Files.exists(debugDir)) {
            Files.createDirectories(debugDir);
        }
        int sizeMb = logging == null || logging.getMaxLogSize() <= 0
                     ? DEFAULT_MAX_LOG_SIZE_MB
                     : logging.getMaxLogSize();
        int files  = logging == null || logging.getMaxLogFiles() <= 0
                     ? DEFAULT_MAX_LOG_FILES
                     : logging.getMaxLogFiles();

        // What earlier runs left behind, before this one adds to it. Each run opens a log of its
        // own, so without this the directory grew by one set per run for the life of the install
        // -- rotation bounds one run's log and nothing bounded the collection of them.
        pruneEarlierRuns(debugDir, files);

        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
        DebugLogFile log = new DebugLogFile(debugDir.resolve("debug_" + timestamp + ".log"),
                                            sizeMb * 1024L * 1024L, files);
        log.openSlot();
        return log;
    }

    /**
     * Deletes the debug logs of earlier runs, newest kept, so the directory stays bounded.
     *
     * <p>Every failure here is reported and skipped: a debug log that cannot be tidied is no reason
     * to start without one.</p>
     *
     * @param debugDir where the debug logs live
     * @param maxFiles how many files the debug log may occupy
     */
    private static void pruneEarlierRuns(Path debugDir, int maxFiles) {
        List<Path> existing = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(debugDir, "debug_*.log")) {
            for (Path entry : entries) {
                if (Files.isRegularFile(entry)) {
                    existing.add(entry);
                }
            }
        } catch (IOException cannotList) {
            StandardError.printLine("Failed to list debug logs for pruning: " + cannotList.getMessage());
            return;
        }

        // One slot short of the limit, because this run is about to open one of its own.
        int keep = Math.max(0, maxFiles - 1);
        if (existing.size() <= keep) {
            return;
        }
        // Newest first; the name carries the run's start time, which keeps the order deterministic
        // when modification times collide.
        existing.sort(Comparator.comparingLong(DebugLogFile::lastModifiedOrZero).reversed()
                                .thenComparing(path -> path.getFileName().toString(),
                                               Comparator.reverseOrder()));
        existing.subList(keep, existing.size()).forEach(DebugLogFile::deleteStale);
    }

    private static void deleteStale(Path stale) {
        try {
            Files.deleteIfExists(stale);
        } catch (IOException cannotDelete) {
            StandardError.printLine("Failed to delete old debug log " + stale + ": "
                                 + cannotDelete.getMessage());
        }
    }

    /** @return the file's modification time, or {@code 0} when it cannot be read */
    private static long lastModifiedOrZero(Path path) {
        try {
            return Files.getLastModifiedTime(path).toMillis();
        } catch (IOException | SecurityException cannotRead) {
            return 0L;
        }
    }

    /** @return the first file of this run's log, which carries the name the run is known by */
    Path path() {
        return first;
    }

    /**
     * Writes one line, and the stack trace that goes with it, then moves to the next slot if this
     * one is full.
     *
     * <p>The trace's bytes are counted with the line's: printed straight to the writer, they were
     * left out of the size, so a log dominated by traces grew past the cap that rotation exists to
     * enforce.</p>
     *
     * @param line  the formatted line
     * @param trace the rendered stack trace, ending in a newline; empty when there is none
     */
    synchronized void write(String line, String trace) {
        writer.println(line);
        if (!trace.isEmpty()) {
            writer.print(trace);
        }
        writer.flush();
        size += line.getBytes(StandardCharsets.UTF_8).length
                + System.lineSeparator().length()
                + trace.getBytes(StandardCharsets.UTF_8).length;
        if (size > maxBytes) {
            rotate();
        }
    }

    /** Writes the closing banner and closes the file. */
    synchronized void close() {
        writer.println(RULE);
        writer.println("Debug Log Closed: " + LocalDateTime.now());
        writer.println(RULE);
        writer.close();
    }

    /**
     * Moves to the next slot, wrapping so the file count bounds how much is kept.
     *
     * <p>Incrementing the slot without wrapping ignores {@code logging.maxLogFiles}: a long run
     * writes {@code debug_….1.log}, {@code .2}, {@code .3} with no end, and the cap bounds one file
     * rather than the log.</p>
     */
    private void rotate() {
        try {
            slot = (slot + 1) % Math.max(1, maxFiles);
            openSlot();
        } catch (IOException e) {
            StandardError.printLine("Failed to rotate debug file: " + e.getMessage());
        }
    }

    /**
     * Opens the current slot and writes its opening banner.
     *
     * <p>Appended to, except when rotation has come back round to a slot this run already filled:
     * reusing a slot has to replace it, or wrapping would simply go on adding to an old full file
     * and the file count would bound nothing.</p>
     */
    private void openSlot() throws IOException {
        if (writer != null) {
            writer.close();
        }
        Path    logPath = slotPath();
        boolean reused  = !usedSlots.add(slot);
        writer = new PrintWriter(new FileWriter(logPath.toFile(), StandardCharsets.UTF_8, !reused), true);
        size   = reused || !Files.exists(logPath) ? 0 : Files.size(logPath);

        writer.println(RULE);
        writer.println("CadetCoder Debug Log - Started: " + LocalDateTime.now());
        writer.println(RULE);
    }

    /** @return the file backing the current slot: the run's own name, then {@code name.N.log} */
    private Path slotPath() {
        if (slot == 0) {
            return first;
        }
        String fileName  = first.getFileName().toString();
        String baseName  = fileName.substring(0, fileName.lastIndexOf('.'));
        String extension = fileName.substring(fileName.lastIndexOf('.'));
        return first.getParent().resolve(baseName + "." + slot + extension);
    }
}
