package com.eonmux.cadetcoder.auth;

import com.eonmux.cadetcoder.logging.CadetLogger;
import com.eonmux.cadetcoder.util.OwnerOnlyFile;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * Where the long-lived GitHub OAuth token behind a Copilot login is kept:
 * {@code <baseDir>/copilot-auth.json}.
 *
 * <p>Nothing holds the token in memory; every lookup reads this file again, so a login made in one
 * process is seen by the next and a logout takes effect at once.</p>
 *
 * <p>Immutable, and therefore safe to use from any thread; two processes writing the file at once
 * is the filesystem's business.</p>
 */
final class CopilotTokenFile {

    private static final CadetLogger  LOG    = CadetLogger.getLogger(GitHubCopilotAuth.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String FILE_NAME = "copilot-auth.json";
    private static final String FIELD     = "github_oauth_token";

    /** The file the token is kept in. */
    private final Path file;

    /** @param baseDir the base directory, which holds the file */
    CopilotTokenFile(Path baseDir) {
        this.file = baseDir.resolve(FILE_NAME);
    }

    /**
     * Writes the token.
     *
     * @param oauthToken the token to store
     * @throws IOException if the token could not be written, or something other than a file is
     *                     where it goes
     */
    void store(String oauthToken) throws IOException {
        Files.createDirectories(file.getParent());
        requireRoom();
        String json = MAPPER.writeValueAsString(Map.of(FIELD, oauthToken));
        createOwnerOnly(file);
        Files.writeString(file, json, StandardCharsets.UTF_8);
        restrict(file);
    }

    /**
     * Refuses a token path taken by something other than a file.
     *
     * <p>Storing narrows whatever is at the path to its owner before writing into it, so a
     * directory in the token's place would lose its owner's permission to enter it, and only then
     * would the write fail on it. Nothing at the path, or a file, is room for the token.</p>
     *
     * @throws IOException if something other than a regular file is at the path
     */
    void requireRoom() throws IOException {
        if (Files.exists(file) && !Files.isRegularFile(file)) {
            throw new IOException("Cannot store the Copilot login at " + file
                                  + ": something other than a file is there. Move or remove it,"
                                  + " then log in again.");
        }
    }

    /**
     * Brings the file into existence owner-only, before anything is written to it. Restricting an
     * absent file does nothing -- there is nothing there to narrow -- so a restrict placed before
     * the write would not help the one case that matters: the first login, where the write itself
     * creates the file, at whatever the umask allows, with the token already in it. Narrowing it
     * afterwards closes the window; not opening one is better.
     */
    private static void createOwnerOnly(Path file) {
        String created = OwnerOnlyFile.createOwnerOnly(file);
        if (created != null) {
            LOG.warn("Could not create " + file + " restricted to this account before writing a "
                     + "long-lived GitHub token into it: " + created);
        }
    }

    /**
     * Narrows the written file to this account. A token that IS on disk but could not be locked
     * down is still a usable login, so this warns rather than failing: refusing here would leave
     * the user with no credential at all on a filesystem that has no permission bits to set.
     */
    private static void restrict(Path file) {
        String failure = OwnerOnlyFile.restrict(file);
        if (failure != null) {
            LOG.warn("Could not restrict permissions on " + file
                     + ", which holds a long-lived GitHub token: " + failure);
        }
    }

    /**
     * Reads the token.
     *
     * @return the stored token, or {@code null} when none is stored or the file cannot be read
     */
    String load() {
        if (!Files.exists(file)) {
            return null;
        }
        try {
            JsonNode n = MAPPER.readTree(Files.readString(file, StandardCharsets.UTF_8));
            return n != null && n.hasNonNull(FIELD) ? n.get(FIELD).asText() : null;
        } catch (IOException unreadable) {
            // An unreadable file is no login; the person is asked to log in again, which rewrites it.
            LOG.debug("Could not read " + file + ": " + unreadable.getMessage());
            return null;
        }
    }

    /**
     * Deletes the token.
     *
     * @return {@code true} if a token file existed and was deleted, {@code false} if there was none
     * @throws IOException if the token could not be removed
     */
    boolean clear() throws IOException {
        try {
            return Files.deleteIfExists(file);
        } catch (IOException e) {
            LOG.warn("Failed to remove Copilot token: " + e.getMessage());
            throw new IOException("Could not remove " + file + ": " + e.getMessage(), e);
        }
    }
}
