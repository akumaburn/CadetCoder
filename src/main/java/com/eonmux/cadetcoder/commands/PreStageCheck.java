package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.git.GitIntegration;
import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.api.errors.JGitInternalException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The warnings {@code commit -a} gives before it stages everything: files whose names suggest
 * secrets, files that are large, and files whose contents look like they hold a credential.
 *
 * <p>It warns and never blocks, and it never prints a matched value, only that a match exists.
 * Stateless.</p>
 */
final class PreStageCheck {

    /** Filenames/extensions that commonly hold secrets and warrant a pre-stage warning. */
    private static final Pattern SENSITIVE_FILE_PATTERN = Pattern.compile(
            "(?i).*(\\.env(\\..*)?|\\.pem|\\.key|\\.p12|\\.pfx|\\.keystore|id_rsa|id_dsa|id_ecdsa|id_ed25519|"
            + "credentials|secrets?)([^/\\\\]*)$");

    /** Lightweight heuristics for secret-looking content. Values are never printed, only that a match exists. */
    private static final Pattern SECRET_CONTENT_PATTERN = Pattern.compile(
            "(?i)(api[_-]?key|secret[_-]?key|access[_-]?token|aws_secret_access_key|private[_-]?key|"
            + "BEGIN [A-Z ]*PRIVATE KEY|password\\s*[=:])");

    /** Files at or above this size (bytes) are flagged as large before a stage-all. */
    private static final long LARGE_FILE_WARN_BYTES = 5L * 1024 * 1024;

    /** Cap how many bytes of any single file the secret heuristic reads. */
    private static final int MAX_SCAN_BYTES_PER_FILE = 256 * 1024;

    private PreStageCheck() {
    }

    /**
     * Warns, before a stage-all, about what it is about to stage.
     *
     * <p>The files are the ones git reports as new or changed, so ignored build output is not among
     * them. Walking the tree instead would warn a commit of secrets in {@code build/classes} files
     * that git never stages.</p>
     *
     * @param git the repository about to be staged
     */
    static void surface(GitIntegration git) {
        OutputFormatter.printHeader("Pre-stage check (stage-all):");
        OutputFormatter.printInfo("All new and changed files in the working tree will be staged.");

        List<Path> candidates;
        try {
            candidates = git.pathsStageAllWouldAdd();
        } catch (GitAPIException | JGitInternalException statusEx) {
            DebugLogger.getInstance().warn(
                    "CommitCommand", "Pre-stage check could not read the status: " + statusEx.getMessage());
            OutputFormatter.printWarning("The files about to be staged could not be listed, so they "
                                         + "were not checked for secrets; review the commit.");
            return;
        }
        Path here = Path.of("").toAbsolutePath();
        for (Path candidate : candidates) {
            warnIfSensitive(here, candidate);
        }
    }

    /**
     * Emits warnings (never values) for a single candidate file based on name, size, and a capped
     * content heuristic.
     */
    private static void warnIfSensitive(Path root, Path candidate) {
        String relative = root.relativize(candidate).toString();
        try {
            if (SENSITIVE_FILE_PATTERN.matcher(candidate.getFileName().toString()).matches()) {
                OutputFormatter.printWarning(
                        "Sensitive-looking file will be staged: " + relative + " (verify it holds no secrets)");
            }

            long size = Files.size(candidate);
            if (size >= LARGE_FILE_WARN_BYTES) {
                OutputFormatter.printWarning(
                        "Large file will be staged: " + relative + " (" + (size / (1024 * 1024)) + " MB)");
            }

            if (containsSecretHeuristic(candidate, size)) {
                OutputFormatter.printWarning(
                        "Possible secret detected in: " + relative + " (review before committing)");
            }
        } catch (IOException fileEx) {
            DebugLogger.getInstance().warn(
                    "CommitCommand", "Could not inspect file for pre-stage check: " + relative);
        }
    }

    /**
     * Reads up to a capped number of bytes and reports only whether a secret-looking token exists.
     * The matched value is never returned or logged. Empty files and files too large to be text
     * worth scanning are skipped.
     */
    private static boolean containsSecretHeuristic(Path candidate, long size) throws IOException {
        if (size == 0 || size > MAX_SCAN_BYTES_PER_FILE * 4L) {
            return false;
        }
        byte[] raw  = Files.readAllBytes(candidate);
        int    len  = Math.min(raw.length, MAX_SCAN_BYTES_PER_FILE);
        String text = new String(raw, 0, len, StandardCharsets.UTF_8);
        return SECRET_CONTENT_PATTERN.matcher(text).find();
    }
}
