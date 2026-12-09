package com.eonmux.cadetcoder.security;

import com.eonmux.cadetcoder.config.SecurityConfig;

import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The rules that decide whether the file commands may open a path: traversal, the project
 * boundary, the {@link ProtectedLocations}, the credential denylist of {@link CredentialFiles} and
 * sandbox mode, with the grants of {@link FileGrants} applied.
 *
 * <p>Thread-safe as far as the security settings it reads are: its own fields are final.</p>
 */
final class FileAccessRules {

    private static final Pattern PATH_TRAVERSAL_PATTERN = Pattern.compile("(\\.\\.)|(\\.\\.[\\\\/])");

    /** How the credential rule treats a dotenv file. */
    private enum CredentialRule {

        /** Every credential file is refused, dotenv files included. */
        ALL_CREDENTIAL_FILES,

        /** A dotenv file passes, for the one caller that shows it with its values hidden. */
        ENVIRONMENT_FILES_MASKED
    }

    private final SecurityConfig security;
    private final CredentialFiles              credentials;
    private final Path                         projectRoot;

    /**
     * @param security    the security settings, read on every check
     * @param credentials the credential files of the run
     * @param projectRoot the project root, absolute and normalized
     */
    FileAccessRules(SecurityConfig security, CredentialFiles credentials,
                    Path projectRoot) {
        this.security    = security;
        this.credentials = credentials;
        this.projectRoot = projectRoot;
    }

    /**
     * Every rule other than the credential rule that refuses a path, in the order they are checked.
     *
     * @param filePath the file asked for
     * @return the rules, in words the person at the terminal reads; empty when none refuses it
     */
    List<String> rulesThatRefuse(String filePath) {
        if (filePath == null || filePath.isBlank()) {
            return List.of("no file was named");
        }
        Path path;
        try {
            path = resolveAgainstProject(filePath);
        } catch (InvalidPathException unreadable) {
            return List.of("its path cannot be read");
        }
        List<String> rules = new ArrayList<>();
        if (PATH_TRAVERSAL_PATTERN.matcher(filePath).find()) {
            rules.add("its path climbs out of a directory with '..'");
        }
        if (isOutsideTheAllowedProject(path)) {
            rules.add("it is outside the project, and security.allowOutsideProject is off");
        }
        if (ProtectedLocations.isProtected(path.toString())) {
            rules.add("it is inside a protected system location");
        }
        if (rules.isEmpty() && security.isSandboxMode()) {
            rules.add("sandbox mode does not allow files of this kind");
        }
        return rules;
    }

    /**
     * Resolves a path against the project root the containment check compares with, rather than
     * against the directory the process started in, so both sides name the same place.
     *
     * @param filePath a path as written
     * @return the path, absolute and normalized
     * @throws InvalidPathException when the text is not a path
     */
    private Path resolveAgainstProject(String filePath) {
        Path given = Paths.get(filePath);
        return (given.isAbsolute() ? given : projectRoot.resolve(given)).normalize();
    }

    /** Whether the containment rule refuses a resolved path. */
    private boolean isOutsideTheAllowedProject(Path path) {
        return !security.isAllowOutsideProject() && !path.startsWith(projectRoot);
    }


    /**
     * Whether {@code read} shows this file only with its values hidden.
     *
     * <p>True for a dotenv file, such as {@code .env} or {@code .env.local}, that every rule but
     * the credential rule allows. A file under {@code .ssh}, a key and CadetCoder's own
     * configuration stay refused whatever they are called, and so does a {@code .env} that is a
     * link to one of them.</p>
     *
     * @param filePath the file asked for
     * @return whether the file is shown masked
     */
    boolean isReadMasked(String filePath) {
        if (filePath == null || filePath.isBlank() || allows(filePath)) {
            return false;
        }
        Path path;
        try {
            path = resolveAgainstProject(filePath);
        } catch (InvalidPathException unreadable) {
            return false;
        }
        if (!isOnlyAnEnvironmentFile(path)
            || !isOpenable(filePath, CredentialRule.ENVIRONMENT_FILES_MASKED)) {
            return false;
        }
        return isMaskableThroughAnyLink(path);
    }

    /** Whether the file a dotenv path leads to, through any link, is itself a maskable dotenv file. */
    private boolean isMaskableThroughAnyLink(Path path) {
        try {
            // Through any link, what is read is the file the link points to.
            Path real = path.toRealPath();
            return real.equals(path)
                   || (isOnlyAnEnvironmentFile(real)
                       && isOpenable(real.toString(), CredentialRule.ENVIRONMENT_FILES_MASKED));
        } catch (IOException | SecurityException missing) {
            // Not there yet: read reports that it is missing, which shows nothing.
            return true;
        }
    }

    /** Whether the credential rule matches a path only because it is a dotenv file. */
    private boolean isOnlyAnEnvironmentFile(Path path) {
        String normalized = path.toString().replace('\\', '/');
        Path   name       = path.getFileName();
        return name != null
               && CredentialFiles.isEnvironmentFile(name.toString().toLowerCase(Locale.ROOT))
               && !CredentialFiles.matchesOtherThanEnvironmentFiles(normalized)
               && !credentials.isTheNamedConfigFile(path);
    }

    /**
     * Whether the file rules let a path be opened.
     *
     * @param filePath the path as written
     * @return whether the path may be opened
     */
    boolean allows(String filePath) {
        return isOpenable(filePath, CredentialRule.ALL_CREDENTIAL_FILES);
    }

    /** {@link #allows(String)}, with dotenv files treated as {@code credentialRule} says. */
    private boolean isOpenable(String filePath, CredentialRule credentialRule) {
        if (filePath == null || filePath.trim().isEmpty()) {
            return false;
        }
        try {
            Path path = resolveAgainstProject(filePath);
            // A path the person allowed for the action running now passes the rules below. A file
            // beneath a directory they allowed passes the location rules, and still answers to the
            // credential rule. The sandbox rule after them always applies. See FileGrants.
            if (!FileGrants.isGranted(path)
                && !passesLocationAndCredentialRules(filePath, path, credentialRule)) {
                return false;
            }
            return passesSandboxRule(path);
        } catch (InvalidPathException | SecurityException unresolvable) {
            // If we can't resolve the path, it's not safe
            return false;
        }
    }

    /**
     * The traversal, containment, protected-location and credential rules.
     *
     * @param filePath       the path as written
     * @param path           the path resolved against the project
     * @param credentialRule how the credential rule treats a dotenv file
     * @return whether every one of them lets the path through
     */
    private boolean passesLocationAndCredentialRules(String filePath, Path path,
                                                     CredentialRule credentialRule) {
        if (PATH_TRAVERSAL_PATTERN.matcher(filePath).find()) {
            return false;
        }
        boolean beneathGrant = FileGrants.isBeneathGrant(path);
        if (!beneathGrant && isOutsideTheAllowedProject(path)) {
            return false;
        }
        if (!beneathGrant && ProtectedLocations.isProtected(path.toString())) {
            return false;
        }
        // Deny well-known credential / secret files regardless of the project-containment policy
        // so secrets are never read, written, or echoed.
        if (!credentials.isCredentialFile(path)) {
            return true;
        }
        return credentialRule == CredentialRule.ENVIRONMENT_FILES_MASKED
               && isOnlyAnEnvironmentFile(path);
    }

    /** Whether sandbox mode, when it is on, lets a file of this kind be opened. */
    private boolean passesSandboxRule(Path path) {
        if (!security.isSandboxMode()) {
            return true;
        }
        Path name = path.getFileName();
        if (name == null) {
            // The file-system root names no file, so its kind cannot be told apart from the ones
            // sandbox mode refuses.
            return false;
        }
        String fileName = name.toString().toLowerCase();
        return !fileName.endsWith(".exe") && !fileName.endsWith(".sh")
               && !fileName.endsWith(".bat") && !fileName.endsWith(".cmd")
               && !fileName.endsWith(".dll") && !fileName.endsWith(".so");
    }
}
