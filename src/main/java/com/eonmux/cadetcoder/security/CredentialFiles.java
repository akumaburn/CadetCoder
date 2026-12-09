package com.eonmux.cadetcoder.security;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.Set;

/**
 * The credential denylist: the files that must never be read, written or echoed, whatever the
 * project-containment policy says.
 *
 * <p>Matched against the NORMALIZED resolved path, never a raw substring, so an in-project file
 * that merely contains one of these tokens in its directory name is not falsely blocked.</p>
 *
 * <p>An instance knows the one credential file that is particular to the run: the settings file
 * {@code --config} named. Everything else here is the same for every run.</p>
 *
 * <p>Immutable and thread-safe.</p>
 */
final class CredentialFiles {

    /**
     * Well-known credential / secret files, as the tail of a path.
     */
    static final Set<String> CREDENTIAL_RELATIVE_PATHS = Set.of(
            ".m2/settings.xml", ".m2/settings-security.xml",
            ".aws/credentials", ".aws/config",
            ".docker/config.json", ".kube/config",
            // CadetCoder's own config file: it stores ai.apiKey / ai.providerApiKeys, which
            // ConfigCommand deliberately redacts when printing. Matched under its ".cadet"
            // parent rather than as a bare "config.json" so ordinary project config files
            // stay readable.
            ".cadet/config.json",
            // The GitHub OAuth token. GitHubCopilotAuth writes this file owner-only precisely
            // because it is a credential; only its sibling config.json was listed here, so `read`
            // printed the token in full.
            ".cadet/copilot-auth.json");

    /**
     * Directories whose entire contents are key material.
     *
     * <p>Matched on a whole path COMPONENT, so {@code notssh/} and {@code my.ssh.docs/} are
     * unaffected -- the same string-prefix mistake the project-containment check had to fix.</p>
     *
     * <p>{@code ReadCommand} carried this rule privately, which meant {@code read} refused these
     * files and {@code commandReferencesCredentialFile} -- the check {@code bash} consults -- did
     * not know about them. A denylist that depends on which command you go through is one rule
     * pretending to be two.</p>
     */
    private static final Set<String> CREDENTIAL_DIRECTORIES = Set.of(".ssh", ".gnupg");

    /** Bare file names that always denote credentials wherever they appear. */
    static final Set<String> CREDENTIAL_FILE_NAMES = Set.of(
            ".netrc", ".npmrc", "id_rsa", "id_dsa", "id_ecdsa", "id_ed25519",
            // Cleartext by design: git stores "https://user:password@host" lines here.
            ".git-credentials", ".pgpass");

    /**
     * Extensions that hold key material, whatever container it is encoded in.
     *
     * <p>{@code .pem} was listed on its own, so the same private key was refused as PEM and
     * printed as PKCS#12. The rest are the containers {@code CommitCommand} already warns about
     * before staging, which is the tool saying in its own words that they hold a secret.</p>
     */
    private static final Set<String> KEY_MATERIAL_EXTENSIONS =
            Set.of(".pem", ".key", ".p12", ".pfx", ".keystore", ".jks");

    /** The {@code .env} extension, as a whole extension. */
    private static final String ENVIRONMENT_FILE_EXTENSION = ".env";

    /**
     * The {@code .env.<name>} variants that are templates rather than secrets.
     *
     * <p>{@code .env.example} and its siblings hold variable NAMES without values and are checked
     * into the repository on purpose. Refusing them would block ordinary work and protect
     * nothing.</p>
     */
    private static final Set<String> ENVIRONMENT_TEMPLATE_VARIANTS =
            Set.of("example", "sample", "template", "dist", "defaults");

    /** The settings file {@code --config} named, absolute and normalized; {@code null} for none. */
    private final Path namedConfigFile;

    /**
     * @param namedConfigFile the settings file {@code --config} named, or {@code null} when the run
     *                        uses the default one
     */
    CredentialFiles(Path namedConfigFile) {
        this.namedConfigFile = namedConfigFile == null ? null
                                                       : namedConfigFile.toAbsolutePath().normalize();
    }

    /**
     * Whether a path, raw or resolved, points at a credential file.
     *
     * @param filePath the path to inspect
     * @return whether it is a credential file
     */
    boolean isCredentialFile(String filePath) {
        if (filePath == null || filePath.trim().isEmpty()) {
            return false;
        }
        try {
            return isCredentialFile(Paths.get(filePath).toAbsolutePath().normalize());
        } catch (InvalidPathException | SecurityException unresolvable) {
            // If the path cannot be resolved, fall back to a conservative check
            // on the raw, slash-normalized string tail.
            return matches(filePath.replace('\\', '/'));
        }
    }

    /**
     * Whether a normalized path points at a credential file.
     *
     * @param path an already-normalized absolute path
     * @return whether it is a credential file
     */
    boolean isCredentialFile(Path path) {
        if (path == null) {
            return false;
        }
        return matches(path.toString().replace('\\', '/')) || isTheNamedConfigFile(path);
    }

    /**
     * Whether a path is the settings file {@code --config} named.
     *
     * <p>That file holds the same API keys as {@code ~/.cadet/config.json}, and it can have any
     * name, so the suffix in {@link #CREDENTIAL_RELATIVE_PATHS} does not find it.</p>
     */
    boolean isTheNamedConfigFile(Path path) {
        return namedConfigFile != null && path.toAbsolutePath().normalize().equals(namedConfigFile);
    }

    /**
     * Matches a forward-slash-normalized path string against the whole credential denylist: bare
     * credential file names, well-known relative suffixes, key material in any container, and
     * dotenv files that hold values.
     *
     * @param normalized a forward-slash path
     * @return whether any rule of the denylist matches it
     */
    static boolean matches(String normalized) {
        if (normalized == null || normalized.isEmpty()) {
            return false;
        }
        return isEnvironmentFile(fileNameOf(normalized).toLowerCase(Locale.ROOT))
               || matchesOtherThanEnvironmentFiles(normalized);
    }

    /**
     * Matches a forward-slash-normalized path against every rule of the denylist but the dotenv
     * rule.
     *
     * @param normalized a forward-slash path
     * @return whether a rule other than the dotenv rule matches it
     */
    static boolean matchesOtherThanEnvironmentFiles(String normalized) {
        if (normalized == null || normalized.isEmpty()) {
            return false;
        }
        String fileName = fileNameOf(normalized);
        return isKeyMaterial(fileName.toLowerCase(Locale.ROOT))
               || CREDENTIAL_FILE_NAMES.contains(fileName)
               || isInsideKeyDirectory(normalized)
               || endsWithCredentialPath(normalized);
    }

    /**
     * Whether a file name is a dotenv file that holds values.
     *
     * <p>Matches {@code .env}, {@code prod.env} and the per-environment variants
     * {@code .env.local} / {@code .env.production}, and not the committed templates. The
     * {@code .env} part must be a whole extension, so {@code .envrc} (a direnv script),
     * {@code environment.ts} and a file simply called {@code env} are untouched.</p>
     *
     * @param lowerFileName the base file name, already lower-cased
     * @return true when the file is a dotenv file holding real values
     */
    static boolean isEnvironmentFile(String lowerFileName) {
        int marker = lowerFileName.indexOf(ENVIRONMENT_FILE_EXTENSION);
        if (marker < 0) {
            return false;
        }
        String rest = lowerFileName.substring(marker + ENVIRONMENT_FILE_EXTENSION.length());
        if (!rest.isEmpty() && !rest.startsWith(".")) {
            return false;
        }
        String variant = rest.isEmpty() ? "" : rest.substring(1);
        return !ENVIRONMENT_TEMPLATE_VARIANTS.contains(variant);
    }

    private static String fileNameOf(String normalized) {
        int lastSlash = normalized.lastIndexOf('/');
        return lastSlash >= 0 ? normalized.substring(lastSlash + 1) : normalized;
    }

    /** Key material anywhere, in any container. */
    private static boolean isKeyMaterial(String lowerFileName) {
        for (String extension : KEY_MATERIAL_EXTENSIONS) {
            if (lowerFileName.endsWith(extension)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Anything under a key directory, matched per component so a directory that merely ends in
     * ".ssh" is a different directory.
     */
    private static boolean isInsideKeyDirectory(String normalized) {
        for (String component : normalized.split("/")) {
            if (CREDENTIAL_DIRECTORIES.contains(component)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Well-known relative suffixes (e.g. ".m2/settings.xml"). A path boundary is required so
     * "anything.m2/settings.xml" does not match unintentionally.
     */
    private static boolean endsWithCredentialPath(String normalized) {
        for (String rel : CREDENTIAL_RELATIVE_PATHS) {
            if (normalized.equals(rel) || normalized.endsWith("/" + rel)) {
                return true;
            }
        }
        return false;
    }
}
