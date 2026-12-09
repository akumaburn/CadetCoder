package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.NoSuchFileException;

/**
 * How a command that reads the file system tells the person that the file system said no.
 *
 * <p>{@code grep} and {@code ls} meet the same three failures and must word them the same way, so
 * the wording lives here once: a path that is not there, a path the process may not open, and any
 * other failure to read.</p>
 */
final class FileSystemFailure {

    /** Where the failure is filed in the command's log. */
    private static final String OPERATION = "execute";

    private FileSystemFailure() {
    }

    /**
     * Records a failure in the command's log and tells the person what it means and what to try.
     *
     * @param log     the command that met the failure
     * @param failure what the file system said
     */
    static void report(LoggingCommandSupport log, IOException failure) {
        if (failure instanceof NoSuchFileException) {
            log.logErrorQuietly(OPERATION, "File or directory not found", failure);
            OutputFormatter.printError("File or directory not found: " + failure.getMessage());
            OutputFormatter.printInfo("Check if the path exists or try using a different path");
        } else if (failure instanceof AccessDeniedException) {
            log.logErrorQuietly(OPERATION, "Access denied to file or directory", failure);
            OutputFormatter.printError("Access denied: " + failure.getMessage());
            OutputFormatter.printInfo("Check file permissions or try running with elevated privileges");
        } else {
            log.logErrorQuietly(OPERATION, "File system operation failed", failure);
            OutputFormatter.printError("File system error: " + failure.getMessage());
            OutputFormatter.printInfo("Check if the file system is accessible and has sufficient permissions");
        }
    }
}
