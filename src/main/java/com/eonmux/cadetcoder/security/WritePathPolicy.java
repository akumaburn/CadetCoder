package com.eonmux.cadetcoder.security;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.function.Predicate;

/**
 * Decides whether a path may be written to.
 *
 * <h2>Why the rule lives here rather than in each command</h2>
 *
 * <p>Every command that writes a file has to answer the same question, and the answer has to be the
 * same one: a policy enforced by three commands out of four is not a policy, it is a gap with a
 * documentation problem. A copy of this rule in each of {@code write}, {@code edit} and
 * {@code multiedit} leaves the next writer -- {@code notebookedit} writes a file like any of
 * them -- free to have no copy at all and accept any path it is handed.</p>
 *
 * <h2>The rule</h2>
 *
 * <ol>
 *   <li>{@link SecurityValidator#isFileAccessAllowed} must accept it. That covers the traversal
 *       pattern, the dangerous-system-path denylist, the credential-file denylist, and the
 *       configured project-containment policy.</li>
 *   <li>The system temporary directory is allowed, matched as a normalized path prefix rather than
 *       as a substring, so a directory merely containing the word "tmp" gains nothing. This
 *       applies only when {@code security.allowOutsideProject} is on, because the first rule
 *       already refuses every path outside the project when it is off.</li>
 *   <li>Otherwise the normalized path must lie inside the working directory. This holds regardless
 *       of {@code security.allowOutsideProject}: a relative traversal and an absolute path that
 *       lands outside are the same escape, and both are refused rather than warned about.</li>
 * </ol>
 *
 * <p>A path the person allowed for the action running now, through {@link FileGrants}, passes
 * the first and third rules.</p>
 *
 * <p>The decision is returned rather than printed, so each caller keeps its own logging and its own
 * failure value.</p>
 *
 * <p>Stateless and thread-safe.</p>
 */
public final class WritePathPolicy {

    /** The outcome of examining one path. */
    public enum Decision {

        /** The path may be written. */
        ALLOWED,

        /** Refused by the shared security policy: traversal, a system path, or a credential file. */
        DENIED_BY_POLICY,

        /** A well-formed path, but one that lies outside the working directory. */
        OUTSIDE_WORKING_DIRECTORY,

        /** The path could not be resolved at all. */
        MALFORMED;

        public boolean isAllowed() {
            return this == ALLOWED;
        }
    }

    private WritePathPolicy() {
    }

    /**
     * Examines one path without writing anything or reporting anything.
     *
     * @param filePath the path a command is about to write to; {@code null} is {@link
     *                 Decision#MALFORMED}
     * @param rules    the run's file rules, which may refuse the path wherever it is
     * @return what the caller is permitted to do
     */
    public static Decision decide(Path filePath, SecurityValidator rules) {
        return decide(filePath, rules::isFileAccessAllowed);
    }

    /**
     * Examines one path, with the file rules given as the test they apply.
     *
     * @param filePath      the path a command is about to write to
     * @param accessAllowed whether the file rules allow a path, as a string
     * @return what the caller is permitted to do
     */
    static Decision decide(Path filePath, Predicate<String> accessAllowed) {
        String workingDirectory = System.getProperty("user.dir");
        if (filePath == null || workingDirectory == null) {
            return Decision.MALFORMED;
        }
        try {
            return decideResolvable(filePath, Paths.get(workingDirectory).toAbsolutePath().normalize(),
                                    accessAllowed);
        } catch (InvalidPathException | SecurityException unresolvable) {
            return Decision.MALFORMED;
        }
    }

    /**
     * Applies the three rules to a path.
     *
     * @param filePath      the path a command is about to write to
     * @param currentDir    the working directory, absolute and normalized
     * @param accessAllowed whether the file rules allow a path
     * @return what the caller is permitted to do
     * @throws InvalidPathException when a path cannot be resolved
     * @throws SecurityException    when the file system refuses to resolve one
     */
    private static Decision decideResolvable(Path filePath, Path currentDir,
                                             Predicate<String> accessAllowed) {
        if (!accessAllowed.test(filePath.toString())) {
            return Decision.DENIED_BY_POLICY;
        }
        Path normalizedFile = normalize(filePath, currentDir);
        if (FileGrants.isGranted(normalizedFile) || isInSystemTemporaryDirectory(normalizedFile)) {
            return Decision.ALLOWED;
        }
        return normalizedFile.startsWith(currentDir)
               ? Decision.ALLOWED
               : Decision.OUTSIDE_WORKING_DIRECTORY;
    }

    private static boolean isInSystemTemporaryDirectory(Path normalizedFile) {
        String systemTmpDir = System.getProperty("java.io.tmpdir");
        return systemTmpDir != null
               && normalizedFile.startsWith(Paths.get(systemTmpDir).toAbsolutePath().normalize());
    }

    /**
     * The path as the policy read it: absolute, with any {@code ..} segments collapsed.
     *
     * @param filePath   the path as supplied
     * @param currentDir the directory a relative path is resolved against
     * @return the normalized absolute path
     */
    public static Path normalize(Path filePath, Path currentDir) {
        return (filePath.isAbsolute() ? filePath : currentDir.resolve(filePath))
                .toAbsolutePath().normalize();
    }

    /**
     * What to tell the user about a refusal.
     *
     * @param decision the refusal; {@link Decision#ALLOWED} has no message
     * @param filePath the path that was examined, named in the malformed-path message
     * @return a message ready to print, or {@code null} when nothing was refused
     */
    public static String reasonFor(Decision decision, Path filePath) {
        switch (decision) {
            case DENIED_BY_POLICY:
                return "Access denied: Path validation failed";
            case OUTSIDE_WORKING_DIRECTORY:
                return "Access denied: Absolute paths outside working directory are not allowed";
            case MALFORMED:
                return "Invalid file path: " + filePath;
            default:
                return null;
        }
    }
}
