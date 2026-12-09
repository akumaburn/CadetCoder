package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.nio.charset.StandardCharsets;

/**
 * Checks a write request before anything touches the disk, and tells the user what is wrong
 * with it.
 *
 * <p>A {@code ..} inside the path is not rejected here: a file may be named
 * {@code my..notes.txt}, and a traversal that leaves the project is caught on the normalized
 * path by the security policy and the write-path policy.</p>
 *
 * <p>Immutable.</p>
 */
final class WriteRequestCheck {

    private static final String INVALID_PATH_CHARACTERS = "*?<>|";

    private final CommandLog   log;
    private final String       usage;
    private final ContentLimit limit;

    /**
     * @param log   the command's log
     * @param usage the command's usage line, shown when no path was given
     * @param limit the most content a write may carry
     */
    WriteRequestCheck(CommandLog log, String usage, ContentLimit limit) {
        this.log   = log;
        this.usage = usage;
        this.limit = limit;
    }

    /**
     * Checks the request, reporting each problem found and warning about an absolute path.
     *
     * @param request the request
     * @return whether the write may go ahead
     */
    boolean passes(WriteRequest request) {
        String targetPath = request.targetPath();
        if (targetPath == null || targetPath.trim().isEmpty()) {
            log.errorQuietly("validateParameters", "File path is empty");
            OutputFormatter.printError("File path cannot be empty");
            OutputFormatter.printInfo("Usage: " + CommandUsage.render(usage));
            return false;
        }
        if (targetPath.chars().anyMatch(c -> INVALID_PATH_CHARACTERS.indexOf(c) >= 0)) {
            log.errorQuietly("validateParameters", "File path contains invalid characters: " + targetPath);
            OutputFormatter.printError("File path contains invalid characters");
            OutputFormatter.printInfo("File paths cannot contain: * ? < > |");
            return false;
        }
        if (looksAbsolute(targetPath)) {
            log.warning("validateParameters", "Absolute path detected: " + targetPath);
            OutputFormatter.printWarning("Using absolute path: " + targetPath);
            OutputFormatter.printInfo("Consider using relative paths for better portability");
        }
        return request.interactive() || isWithinLimit(request.content());
    }

    private static boolean looksAbsolute(String targetPath) {
        return targetPath.startsWith("/") || targetPath.startsWith("\\")
               || targetPath.length() > 1 && targetPath.charAt(1) == ':';
    }

    private boolean isWithinLimit(String content) {
        if (content == null) {
            log.warning("validateParameters", "Content is null");
            OutputFormatter.printWarning("Content is null, will write an empty file");
            return true;
        }
        if (!limit.admits(content.getBytes(StandardCharsets.UTF_8).length)) {
            limit.reportExceeded(log, "validateParameters");
            return false;
        }
        return true;
    }
}
