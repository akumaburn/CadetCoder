package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.SecurityConfig;
import com.eonmux.cadetcoder.ui.OutputFormatter;

/**
 * The most content one write may carry, in UTF-8 bytes.
 *
 * <p>Bytes, because that is the unit the file is written in and the setting is named for.
 * Counted in chars, multi-byte text got through at up to three times the limit.</p>
 *
 * <p>Immutable.</p>
 *
 * @param maxBytes the largest content allowed, in bytes
 */
record ContentLimit(long maxBytes) {

    private static final long BYTES_PER_MB = 1024L * 1024L;

    /**
     * The limit the security configuration sets.
     *
     * @param security the security settings
     * @return the configured limit
     */
    static ContentLimit configured(SecurityConfig security) {
        return new ContentLimit(security.getMaxFileContentBytes());
    }

    /**
     * Whether content of the given size is within the limit.
     *
     * @param bytes the content's size in bytes
     * @return {@code true} if it may be written
     */
    boolean admits(long bytes) {
        return bytes <= maxBytes;
    }

    /**
     * Logs and tells the user that content went over the limit.
     *
     * @param log       the command's log
     * @param operation where the content was measured, for the log
     */
    void reportExceeded(CommandLog log, String operation) {
        log.errorQuietly(operation, "Content size exceeds maximum limit");
        OutputFormatter.printError("Content size exceeds maximum limit (" + (maxBytes / BYTES_PER_MB) + "MB)");
    }
}
