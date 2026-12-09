package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.context.FilePathResolver;
import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.logging.SecurityOutcome;
import com.eonmux.cadetcoder.security.FileGrants;
import com.eonmux.cadetcoder.security.SecurityValidator;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.InteractivePrompts;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * The file a {@code read} shows, once the rules allow it.
 *
 * <p>Every refusal is printed here, with the rule that refused, so a caller that gets no file back
 * has nothing left to report.</p>
 */
final class ReadTarget {

    private final LoggingCommandSupport log;
    /** The run's file rules, which decide whether a path may be read. */
    private final SecurityValidator     validator;
    /** Finds a file of a similar name when the path asked for does not exist. */
    private final FilePathResolver      resolver;

    /**
     * @param log       where the security decisions and the search steps are recorded
     * @param validator the run's file rules, which decide whether a path may be read
     * @param resolver  finds a file of a similar name when the path asked for does not exist
     */
    ReadTarget(LoggingCommandSupport log, SecurityValidator validator, FilePathResolver resolver) {
        this.log       = log;
        this.validator = validator;
        this.resolver  = resolver;
    }

    /**
     * The regular file a path names, when the rules allow it to be read.
     *
     * @param filePath the path as the caller wrote it
     * @return the file, or {@code null} when it was refused or not found (already reported)
     */
    Path resolve(String filePath) {
        if (reportedAsRefused(filePath, validator)) {
            return null;
        }
        Path path = locate(filePath, validator);
        return path == null || reportedAsNotShowable(path) ? null : path;
    }

    /**
     * Refuses a path the rules hold, saying why.
     *
     * <p>A sensitive system file is named first, so the user gets a specific, actionable message
     * rather than the generic security-policy denial that would otherwise shadow it.</p>
     *
     * @return whether the path was refused, and the refusal printed
     */
    private boolean reportedAsRefused(String filePath, SecurityValidator validator) {
        if (isSensitiveSystemFile(filePath)) {
            log.logSecurityEvent("FILE_ACCESS_DENIED", "Sensitive system file blocked: " + filePath, SecurityOutcome.BLOCKED);
            OutputFormatter.printError("Cannot read sensitive system files");
            OutputFormatter.printInfo("File path: " + filePath);
            return true;
        }
        log.logStep("Performing security validation");
        DebugLogger debugLogger = DebugLogger.getInstance();
        String      whyRefused  = validator.whyFileIsRefused(filePath);
        if (whyRefused != null) {
            log.logSecurityEvent("FILE_ACCESS_DENIED", "File access blocked by security policy: " + filePath, SecurityOutcome.BLOCKED);
            debugLogger.logSecurityEvent("FILE_READ", filePath, SecurityOutcome.BLOCKED);
            OutputFormatter.printError("Access denied: the file was not read, because " + whyRefused + ".");
            OutputFormatter.printInfo("File path: " + filePath);
            return true;
        }
        log.logSecurityEvent("FILE_ACCESS_GRANTED", "File access allowed: " + filePath, SecurityOutcome.ALLOWED);
        debugLogger.logSecurityEvent("FILE_READ", filePath, SecurityOutcome.ALLOWED);
        return false;
    }

    /**
     * The file to read: the exact requested path when it exists, and a project-wide search only
     * when it does not.
     *
     * <p>That order avoids reading an unintended same-named file elsewhere in the project when the
     * caller gave a path that already resolves to a real file (read-7).</p>
     *
     * @return the file, or {@code null} when the read is abandoned (already reported)
     */
    private Path locate(String filePath, SecurityValidator validator) {
        Path currentDir   = Paths.get(System.getProperty("user.dir"));
        Path requestedAbs = Paths.get(filePath).isAbsolute()
                ? Paths.get(filePath).normalize()
                : currentDir.resolve(filePath).normalize();
        if (Files.exists(requestedAbs)) {
            return requestedAbs;
        }
        Path path = handleResolution(resolver.resolve(filePath, currentDir), validator);
        // Surface which file was actually read when it differs from the requested path, so the
        // caller knows a fallback search was used.
        if (path != null && !path.normalize().equals(requestedAbs)) {
            OutputFormatter.printInfo("Requested '" + filePath + "' was not found; reading: " + path);
            log.logStep("Path fallback", "Requested '" + filePath + "' -> reading '" + path + "'");
        }
        return path;
    }

    /**
     * Resolves the outcome of a {@link FilePathResolver} fallback search into a
     * concrete path to read, or {@code null} when the read should be aborted
     * (an error message has already been printed in that case).
     *
     * <p>Behavior:
     * <ul>
     *   <li>Single auto-resolved match: re-runs the resolved path through the
     *       full security access check before accepting it (read-2), matching
     *       the alternatives branch.</li>
     *   <li>Multiple matches in non-interactive/agentic mode: does NOT prompt on
     *       stdin (which would stall the agentic loop); instead returns the
     *       alternatives as an error message so the model can retry with an
     *       exact path (read-3).</li>
     *   <li>Multiple matches in interactive mode: prompts the user to select.</li>
     *   <li>No match: prints the resolver error message.</li>
     * </ul>
     *
     * @param resolved  the resolver result for a non-existent requested path
     * @param validator the security validator used for access checks
     * @return the path to read, or {@code null} if the read must be aborted
     */
    private Path handleResolution(FilePathResolver.ResolvedPath resolved, SecurityValidator validator) {
        if (resolved.exists()) {
            return allowedMatch(resolved.getPath(), validator);
        }
        OutputFormatter.printError(resolved.getErrorMessage());
        if (!resolved.hasAlternatives()) {
            return null;
        }
        // In non-interactive/agentic mode never block on stdin: return the
        // alternatives as an error so the model retries with an exact path.
        if (!InteractivePrompts.isOn()) {
            OutputFormatter.printInfo("Multiple files match. Re-run '" + CommandUsage.prefix() + "read' with an exact path from the list above.");
            log.logStep("Alternatives (non-interactive)", "Returned alternatives without prompting");
            return null;
        }
        Path selected = resolved.selectFromAlternatives();
        if (selected == null) {
            return null;
        }
        if (!validator.isFileAccessAllowed(selected.toString())) {
            OutputFormatter.printError("Access denied: Selected file blocked by security policy");
            return null;
        }
        return selected;
    }

    /** The single auto-resolved match, once it passes the full security access check (read-2). */
    private Path allowedMatch(Path match, SecurityValidator validator) {
        if (!validator.isFileAccessAllowed(match.toString())) {
            log.logSecurityEvent("FILE_ACCESS_DENIED",
                                 "Auto-resolved file blocked by security policy: " + match, SecurityOutcome.BLOCKED);
            OutputFormatter.printError("Access denied: Resolved file blocked by security policy");
            OutputFormatter.printInfo("File path: " + match);
            return null;
        }
        return match;
    }

    /**
     * Refuses a resolved path that is not a file that may be shown.
     *
     * @return whether it was refused, and the refusal printed
     */
    private boolean reportedAsNotShowable(Path path) {
        // Defense-in-depth: re-check the resolved path for sensitive system files.
        if (isSensitiveSystemFile(path.toString())) {
            OutputFormatter.printError("Cannot read sensitive system files");
            return true;
        }
        if (!Files.isRegularFile(path)) {
            OutputFormatter.printError("Not a regular file: " + path);
            return true;
        }
        return false;
    }

    /**
     * Determines whether a path points at a well-known sensitive system file
     * (credentials, keys, password databases) that must never be read.
     *
     * @param pathStr the path to inspect (raw or resolved)
     * @return true if the path is a sensitive system file
     */
    private boolean isSensitiveSystemFile(String pathStr) {
        if (pathStr == null || FileGrants.covers(pathStr)) {
            // The person allowed this read when the rules held the file; see FileQuestion.
            return false;
        }
        if (pathStr.contains("/etc/passwd") || pathStr.contains("/etc/shadow")) {
            return true;
        }
        // Everything else -- ~/.ssh and ~/.gnupg included -- comes from the shared denylist, so
        // `read` and `bash` refuse the same files.
        return validator.isSensitiveCredentialFile(pathStr);
    }
}
