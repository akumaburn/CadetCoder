package com.eonmux.cadetcoder.security;

import java.io.File;
import java.nio.file.InvalidPathException;
import java.nio.file.Paths;
import java.util.Set;

/**
 * The protected system locations ({@code /etc}, {@code /boot}, {@code C:\Windows}, ...), applied
 * alike to the files the file commands open and to the arguments and redirections of a shell
 * command.
 *
 * <p>One test for both, because with a test for each {@code read /etc/shadow} can be denied while
 * {@code bash "cat /etc/shadow"} is not.</p>
 *
 * <p>Stateless and thread-safe.</p>
 */
final class ProtectedLocations {

    private static final Set<String> DANGEROUS_PATHS = Set.of(
            "/etc", "/boot", "/proc", "/sys", "/dev", "/root",
            "C:\\Windows", "C:\\System32", "C:\\Program Files");

    /**
     * Device files that are not files.
     *
     * <p>{@code /dev} is a protected location, and {@code > /dev/null} is how half the shell
     * commands anyone writes discard output. These three carry nothing and store nothing, so the
     * protection has nothing to protect there.</p>
     */
    private static final Set<String> HARMLESS_DEVICES =
            Set.of("/dev/null", "/dev/stdout", "/dev/stderr");

    private ProtectedLocations() {
    }

    /**
     * Whether a resolved path points into a protected system location.
     *
     * <p>The prefix semantics (and the separator normalization) are exactly the ones the file
     * check has always used.</p>
     *
     * @param canonicalPath the path to test, normally already absolute and normalized
     * @return true if the path lies under a protected system location
     */
    static boolean isProtected(String canonicalPath) {
        if (canonicalPath == null || canonicalPath.isEmpty()) {
            return false;
        }
        // Handle both forward and backward slashes
        String normalizedCanonicalPath = canonicalPath.replace('\\', File.separatorChar);
        for (String dangerousPath : DANGEROUS_PATHS) {
            String normalizedDangerousPath = dangerousPath.replace('\\', File.separatorChar);
            if (normalizedCanonicalPath.startsWith(normalizedDangerousPath)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param target a file a command opens
     * @return whether it is one of the devices that carry and store nothing
     */
    static boolean isHarmlessDevice(String target) {
        return HARMLESS_DEVICES.contains(target);
    }

    /**
     * Whether one command token is an absolute path into a protected system location.
     *
     * <p>Option tokens are skipped, except for the value of a {@code --flag=/path} form.</p>
     *
     * @param token the token as the shell would read it, quotes already removed
     * @return whether it points somewhere protected
     */
    static boolean isProtectedArgument(String token) {
        if (token.isEmpty() || HARMLESS_DEVICES.contains(token)) {
            return false;
        }
        if (!token.startsWith("-") && isProtectedPathToken(token)) {
            return true;
        }
        int equals = token.indexOf('=');
        return equals >= 0 && isProtectedPathToken(token.substring(equals + 1));
    }

    /** Whether a single command token is an absolute path inside a protected system location. */
    private static boolean isProtectedPathToken(String token) {
        if (!isAbsolutePathToken(token)) {
            return false;
        }
        if (isProtected(token)) {
            return true;
        }
        try {
            return isProtected(Paths.get(token).normalize().toString());
        } catch (InvalidPathException unparseable) {
            // The raw check above has already been applied, so treat the normalized variant as
            // simply unavailable rather than failing the whole command.
            return false;
        }
    }

    /** Whether a token looks like an absolute path on either POSIX ({@code /x}) or Windows ({@code C:\x}). */
    private static boolean isAbsolutePathToken(String token) {
        if (token.startsWith("/") || token.startsWith("\\")) {
            return true;
        }
        return token.length() >= 3 && Character.isLetter(token.charAt(0)) && token.charAt(1) == ':'
               && (token.charAt(2) == '/' || token.charAt(2) == '\\');
    }
}
