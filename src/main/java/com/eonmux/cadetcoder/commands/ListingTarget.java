package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.logging.SecurityOutcome;
import com.eonmux.cadetcoder.security.FileGrants;
import com.eonmux.cadetcoder.security.SecurityValidator;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.PlaceholderPath;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Which path a listing shows, once the security rules and placeholder substitution have had their
 * say.
 */
final class ListingTarget {

    private final LoggingCommandSupport log;
    private final FileAccess            access;

    /**
     * @param log    where each decision is recorded
     * @param access the file rules a path is put to, and what a placeholder is resolved past
     */
    ListingTarget(LoggingCommandSupport log, FileAccess access) {
        this.log    = log;
        this.access = access;
    }

    /**
     * Gates listing behind the shared {@link SecurityValidator} policy: rejects paths that escape
     * the configured project root (unless {@code allowOutsideProject} is enabled), sensitive
     * credential / system files, and path-traversal attempts. Emits a clear, user-facing error and
     * returns {@code false} when access is denied.
     *
     * @param requestedPath the raw path requested by the caller
     * @return {@code true} if listing is permitted, {@code false} otherwise
     */
    boolean accessAllowed(String requestedPath) {
        SecurityValidator validator = access.rules();

        // A path the person allowed for this action passes here as it does in the shared rules.
        if (!FileGrants.covers(requestedPath) && validator.isSensitiveCredentialFile(requestedPath)) {
            log.logSecurityEvent("LS_ACCESS_DENIED", "Sensitive credential file blocked: " + requestedPath, SecurityOutcome.BLOCKED);
            OutputFormatter.printError("Access denied: cannot list sensitive credential files");
            OutputFormatter.printInfo("Path: " + requestedPath);
            return false;
        }

        if (!validator.isFileAccessAllowed(requestedPath)) {
            log.logSecurityEvent("LS_ACCESS_DENIED", "Path blocked by security policy: " + requestedPath, SecurityOutcome.BLOCKED);
            OutputFormatter.printError("Access denied: path blocked by security policy");
            OutputFormatter.printInfo("Path: " + requestedPath);
            OutputFormatter.printInfo("Listing is restricted to the project root unless 'allowOutsideProject' is enabled");
            return false;
        }

        log.logSecurityEvent("LS_ACCESS_GRANTED", "Path access allowed: " + requestedPath, SecurityOutcome.ALLOWED);
        return true;
    }

    /**
     * Resolves the requested path to an existing, policy-approved {@link Path} to list.
     *
     * <p>Resolution order:
     * <ol>
     *   <li>If the path exists, it is used verbatim. An existing path is never reclassified
     *       as a placeholder, so a real directory is never silently rewritten.</li>
     *   <li>If the path does not exist, placeholder substitution is attempted. A substituted
     *       path is only accepted when it actually exists AND passes the security policy.</li>
     *   <li>Otherwise the command fails fast with "Path does not exist: &lt;path&gt;".</li>
     * </ol>
     *
     * @param requestedPath the validated (non-empty) requested path
     * @return the resolved absolute path to list, or nothing if resolution failed (an error has
     *         already been reported to the user)
     */
    Optional<Path> resolved(String requestedPath) {
        Path root   = access.rules().projectRoot();
        Path direct = root.resolve(requestedPath).normalize();
        if (Files.exists(direct)) {
            return Optional.of(direct);
        }

        String substituted = PlaceholderPath.resolvedDirectory(
                requestedPath, root, message -> log.logWarning("Directory search", message),
                access.treeWalk());
        if (!substituted.equals(requestedPath)) {
            Path candidate = root.resolve(substituted).normalize();
            if (Files.exists(candidate) && accessAllowed(substituted)) {
                log.logStep("Path substitution", "Substituted '" + requestedPath + "' with '" + substituted + "'");
                OutputFormatter.printInfo("Substituted path: '" + requestedPath + "' → '" + substituted + "'");
                return Optional.of(candidate);
            }
        }

        // Fail fast: do not fuzzy-resolve into an unrelated file/directory.
        reportPathDoesNotExist(requestedPath, root, log);
        return Optional.empty();
    }

    /**
     * Reports a clear "path does not exist" error, adding a placeholder hint when the
     * requested path looks like an unresolved placeholder.
     */
    private static void reportPathDoesNotExist(String requestedPath, Path root,
                                               LoggingCommandSupport log) {
        log.logErrorQuietly("execute", "Path does not exist: " + requestedPath);
        OutputFormatter.printError("Path does not exist: " + requestedPath);
        OutputFormatter.printInfo("Check if the path exists or try using a different path");

        if (PlaceholderPath.looksLikeStandIn(requestedPath)) {
            StringBuilder suggestion = new StringBuilder(
                    "The path appears to be a placeholder. Try using an actual path");
            if (!requestedPath.equals("src") && Files.exists(root.resolve("src"))) {
                suggestion.append(" like 'src' or '.'");
            } else {
                suggestion.append(" like '.' for the current directory");
            }
            OutputFormatter.printInfo(suggestion.toString());
        }
    }
}
