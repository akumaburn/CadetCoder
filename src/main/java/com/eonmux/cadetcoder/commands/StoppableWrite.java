package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.AtomicFileWrite;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.BooleanSupplier;

/**
 * Puts the content of a {@code write} on disk: creates the folders it needs, says so when the
 * content is large, and lets the user stop a large write between chunks.
 *
 * <p>The file itself is replaced by {@link AtomicFileWrite}, so a reader never sees it partly
 * written, a replaced file keeps its permissions, and a stopped write leaves it as it was.</p>
 *
 * <p>Not thread-safe: one instance serves the writes of one command run.</p>
 */
final class StoppableWrite {

    private static final int LARGE_FILE_BYTES     = 1024 * 1024;
    private static final int BYTES_PER_MB         = 1024 * 1024;
    private static final int PROGRESS_FLOOR_BYTES = 10 * 1024 * 1024;
    private static final int PROGRESS_STEP_BYTES  = 5 * 1024 * 1024;

    private final CommandLog      log;
    private final BooleanSupplier stopRequested;

    /**
     * @param log           the command's log, which records each stage of the write
     * @param stopRequested answers whether the user has asked the command to stop
     */
    StoppableWrite(CommandLog log, BooleanSupplier stopRequested) {
        this.log           = log;
        this.stopRequested = stopRequested;
    }

    /**
     * Writes the content as UTF-8, creating missing parent directories first.
     *
     * <p>Content over {@value #LARGE_FILE_BYTES} bytes is announced, and can be stopped between
     * chunks.</p>
     *
     * @param path    the file to write
     * @param content the content
     * @return {@code true} if the content was written; {@code false} if the user stopped it, in
     *         which case the target is untouched
     * @throws IOException if a directory cannot be created, or staging or the move fails; the
     *                     target is then left untouched
     */
    boolean write(Path path, String content) throws IOException {
        Path parent = path.getParent();
        if (parent != null && !Files.exists(parent)) {
            log.step("Creating directories", "Creating parent directories: " + parent);
            Files.createDirectories(parent);
        }
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        if (bytes.length <= LARGE_FILE_BYTES) {
            AtomicFileWrite.write(path, bytes);
            return true;
        }
        log.step("Large file detected", "Content size: " + (bytes.length / BYTES_PER_MB) + "MB");
        OutputFormatter.printInfo("Writing large file (" + (bytes.length / BYTES_PER_MB) + "MB)");
        return AtomicFileWrite.write(path, bytes, staged -> stopsAt(staged, bytes.length));
    }

    /** Whether the user asked a large write to stop; logs its progress while it goes on. */
    private boolean stopsAt(int staged, int total) {
        if (stopRequested.getAsBoolean()) {
            log.step("File writing", "Interrupted by user after staging " + staged + " bytes");
            OutputFormatter.printWarning("Operation interrupted by user");
            return true;
        }
        if (total > PROGRESS_FLOOR_BYTES && staged % PROGRESS_STEP_BYTES == 0) {
            log.step("Write progress", String.format("%.1f%% complete", (double) staged / total * 100));
        }
        return false;
    }
}
