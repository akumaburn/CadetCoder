package com.eonmux.cadetcoder.security;

import java.nio.file.FileSystems;
import java.nio.file.Paths;

/**
 * Whether a shell command line names a credential file, literally or through a glob.
 *
 * <p>This is best-effort defense-in-depth, not a full shell parser: the command is split on
 * whitespace, each token is unquoted and {@code '~'}-expanded, then matched against the credential
 * denylist of {@link CredentialFiles} (both as a resolved path and as a raw, slash-normalized
 * tail). Constructs that hide the target (command substitution, variable expansion) are out of
 * scope.</p>
 *
 * <p>Stateless and thread-safe.</p>
 */
final class CredentialReferences {

    private CredentialReferences() {
    }

    /**
     * Whether any token of a shell command references a protected credential file.
     *
     * @param command     the shell command line to inspect
     * @param credentials the credential files of the run
     * @return true if any token references a protected credential file
     */
    static boolean inCommand(String command, CredentialFiles credentials) {
        if (command == null || command.trim().isEmpty()) {
            return false;
        }
        String home = System.getProperty("user.home");
        for (String token : command.trim().split("\\s+")) {
            if (isCredentialToken(token, home, credentials)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether one whitespace-delimited token names a credential file.
     *
     * @param token one token of the command line
     * @param home        the home directory a leading {@code ~} expands to, or {@code null}
     * @param credentials the credential files of the run
     * @return whether the token, or a file its glob could expand to, is a credential file
     */
    private static boolean isCredentialToken(String token, String home, CredentialFiles credentials) {
        // Drop quote characters AND escaping backslashes the shell strips before it opens
        // the path, so the candidate reflects what the shell actually reads. Without this,
        // whitespace-split stray quotes (bash -c "cat ~/.m2/settings.xml") or an escape
        // (cat ~/.m2/\settings.xml) would defeat the match.
        String candidate = token.replace("\"", "").replace("'", "").replace("\\", "");
        if (candidate.isEmpty()) {
            return false;
        }
        if (home != null && (candidate.equals("~") || candidate.startsWith("~/"))) {
            candidate = home + candidate.substring(1);
        }
        String normalized = candidate.replace('\\', '/');
        // Resolved-path and raw basename/suffix match on the literal token.
        if (credentials.isCredentialFile(candidate) || CredentialFiles.matches(normalized)) {
            return true;
        }
        // A shell glob (* or ?) can expand to a credential file the literal match misses
        // (cat ~/.m2/s*.xml, cat ~/.ssh/id_rs?). These metacharacters are not blocked
        // upstream, so test whether the glob could match a protected file.
        return (normalized.indexOf('*') >= 0 || normalized.indexOf('?') >= 0)
               && globCouldMatchCredential(normalized);
    }

    /**
     * Whether a token containing shell glob wildcards ({@code *}/{@code ?}) could expand to a
     * protected credential file: its basename glob matches a bare credential file name
     * ({@code id_rsa} family, {@code .netrc}, ...), is a {@code *.pem} read, or matches the
     * secret file of a credential directory the token points into (e.g. {@code .m2/s*.xml}).
     * Scoped so ordinary globs over non-secret directories (e.g. {@code *.java},
     * {@code .m2/repository/foo*.jar}) are not falsely blocked.
     */
    private static boolean globCouldMatchCredential(String normalizedPath) {
        int    slash = normalizedPath.lastIndexOf('/');
        String dir   = slash >= 0 ? normalizedPath.substring(0, slash) : "";
        String base  = slash >= 0 ? normalizedPath.substring(slash + 1) : normalizedPath;

        // A globbed PEM key read (e.g. *.pem, server*.pem). Lower-cased for consistency with
        // the literal-token PEM check.
        if (base.toLowerCase().endsWith(".pem")) {
            return true;
        }
        return globMatchesCredentialName(base) || globMatchesCredentialPath(dir, base);
    }

    /**
     * Glob over a bare credential file name that is sensitive anywhere. Anchored so a bare
     * wildcard (e.g. `ls *`, `cat src/*`, `grep foo *`) is NOT mistaken for a credential
     * reference and wrongly blocked.
     */
    private static boolean globMatchesCredentialName(String base) {
        for (String name : CredentialFiles.CREDENTIAL_FILE_NAMES) {
            if (anchoredGlobMatch(base, name)) {
                return true;
            }
        }
        return false;
    }

    /** Glob over the secret file of a credential directory the token points into. */
    private static boolean globMatchesCredentialPath(String dir, String base) {
        // The directory segment may ITSELF be globbed (e.g. ~/.m*/settings.xml -> ~/.m2/...), so
        // match it with a glob-aware, literal-anchored comparison rather than a plain compare.
        // The file part stays unanchored: a bare wildcard IS blocked here because it only
        // applies once the directory is confirmed to be a credential directory.
        String dirLast = dir.substring(dir.lastIndexOf('/') + 1);
        for (String rel : CredentialFiles.CREDENTIAL_RELATIVE_PATHS) {
            int    s       = rel.lastIndexOf('/');
            String relDir  = s >= 0 ? rel.substring(0, s) : "";
            String relFile = s >= 0 ? rel.substring(s + 1) : rel;
            if (anchoredGlobMatch(dirLast, relDir) && globMatches(base, relFile)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether {@code segment} matches {@code target} either literally or as a shell glob that
     * shares a NON-EMPTY literal prefix with {@code target}. The literal-prefix anchor stops a
     * bare wildcard-only segment (e.g. a lone {@code *}) from matching every target, which would
     * over-block ordinary commands.
     */
    private static boolean anchoredGlobMatch(String segment, String target) {
        if (segment.equals(target)) {
            return true;
        }
        int wildcard = -1;
        for (int k = 0; k < segment.length(); k++) {
            char c = segment.charAt(k);
            if (c == '*' || c == '?') {
                wildcard = k;
                break;
            }
        }
        if (wildcard <= 0) {
            // No wildcard (and not literally equal), or a leading wildcard with no literal anchor.
            return false;
        }
        return target.startsWith(segment.substring(0, wildcard)) && globMatches(segment, target);
    }

    /** Matches a shell glob (only {@code *}/{@code ?} expected here) against a literal name. */
    private static boolean globMatches(String globPattern, String literal) {
        try {
            return FileSystems.getDefault()
                    .getPathMatcher("glob:" + globPattern).matches(Paths.get(literal));
        } catch (IllegalArgumentException unmatchable) {
            // A malformed glob (PatternSyntaxException) or a name that is no path
            // (InvalidPathException): neither expands to the credential file.
            return false;
        }
    }
}
