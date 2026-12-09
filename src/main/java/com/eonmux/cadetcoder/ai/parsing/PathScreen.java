package com.eonmux.cadetcoder.ai.parsing;

import com.eonmux.cadetcoder.ai.parsing.SecurityValidator.SecurityLevel;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.regex.Pattern;

/**
 * The screen a file path an action names passes through. Nothing here refuses: every path it
 * notices is put to the person before the action runs.
 */
final class PathScreen {

    private static final Pattern SYSTEM_PATH_PATTERN = Pattern.compile(
        "^(/etc/|/bin/|/sbin/|/usr/bin/|/usr/sbin/|/boot/|/sys/|/proc/|C:\\\\Windows\\\\|C:\\\\Program Files)",
        Pattern.CASE_INSENSITIVE
    );

    private PathScreen() {}

    /**
     * Screens a path and records what was found.
     *
     * @param filePath the path the action names
     * @param findings receives the warnings and risk the path carries
     */
    static void screen(String filePath, SecurityFindings findings) {
        // A system path is put to the person before the action runs; see ActionRun.
        if (SYSTEM_PATH_PATTERN.matcher(filePath).find()) {
            findings.warn("Needs approval to open a system path: " + filePath, SecurityLevel.HIGH);
        }
        if (filePath.contains("..") || filePath.contains("~")) {
            findings.warn("Path traversal detected: " + filePath, SecurityLevel.MEDIUM);
        }
        // A hidden file might hold sensitive data.
        if (filePath.contains("/.") && !filePath.endsWith("/.gitignore")
            && !filePath.endsWith("/.gitattributes")) {
            findings.warn("Access to hidden file: " + filePath, SecurityLevel.MEDIUM);
        }
    }

    /**
     * Whether a path lies inside the project.
     *
     * @param filePath    the path
     * @param projectRoot the project's root directory
     * @return whether it does; {@code false} for a path that cannot be read, to err on the side of
     *         caution
     */
    static boolean isWithinProject(String filePath, String projectRoot) {
        try {
            Path path = Paths.get(filePath).normalize().toAbsolutePath();
            Path root = Paths.get(projectRoot).normalize().toAbsolutePath();
            return path.startsWith(root);
        } catch (InvalidPathException unreadable) {
            return false;
        }
    }
}
