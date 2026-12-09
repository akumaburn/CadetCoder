package com.eonmux.cadetcoder.session;

import com.eonmux.cadetcoder.logging.DebugLogger;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.File;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;

/**
 * Session documents on disk: how one is recognised, read, compared and written.
 *
 * <p>Thread-safe: the mapper is configured once and only used afterwards, which Jackson allows
 * from any number of threads, and nothing else is held.</p>
 */
final class SessionDocuments {

    private final ObjectMapper mapper = newMapper();

    /**
     * The reader/writer for session documents.
     *
     * <h2>Why unknown properties are ignored</h2>
     *
     * <p>Jackson's default is to fail on a property the class does not declare, and failing to read
     * a session is not a small failure here: the session manager responds to it by starting a fresh
     * one, which is to say by discarding the conversation. That turns any change to the shape of a
     * session — a field renamed, a field removed, a field written by a newer build and read by an
     * older one — into silent data loss for every session already on disk.</p>
     *
     * <p>{@link SessionState} and {@link TranscriptEntry} say this for themselves, so any reader is
     * safe with them. This covers the rest of the document: a session also carries types this
     * package does not own, and a field added to one of those must not cost a conversation
     * either.</p>
     *
     * @return the configured mapper
     */
    private static ObjectMapper newMapper() {
        return new ObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    }

    /**
     * @param state a session
     * @return the session as JSON, without the {@code lastModified} stamp that every write changes
     */
    JsonNode contentOf(SessionState state) {
        ObjectNode tree = mapper.valueToTree(state);
        tree.remove("lastModified");
        return tree;
    }

    /**
     * Reads a session document defensively.
     *
     * @param file the file to read
     * @return the deserialized session, or {@code null} if the file is not a session document
     */
    SessionState read(File file) {
        try {
            JsonNode root = mapper.readTree(file);
            if (root == null) {
                debug("Skipping empty session file: " + file.getName());
                return null;
            }
            if (!isSessionDocument(root)) {
                debug("Skipping file that is not a session: " + file.getName());
                return null;
            }
            return mapper.treeToValue(root, SessionState.class);
        } catch (IOException e) {
            debug("Skipping unreadable session file " + file.getName() + ": " + e.getMessage());
            return null;
        }
    }

    /**
     * Whether a JSON document is one of this component's.
     *
     * <h2>Why the question is asked directly</h2>
     *
     * <p>Leaving it to Jackson refusing to bind an unknown property -- a session log or any other
     * document sharing the directory failing to deserialize, and the failure read as "not a
     * session" -- would make a second promise nobody wants: that a session document must contain
     * nothing this build does not recognise. Since an unreadable session is treated as a reason to
     * start a fresh one, that promise would turn every change to the shape of {@link SessionState}
     * into silent loss of the conversations already on disk.</p>
     *
     * <p>So the question is asked here instead, of the fields a session actually has: it names a
     * session and records when that session began. {@code SessionLogger}'s documents — the ones
     * that share this directory in practice — carry a {@code logType} and a {@code startTime} and
     * satisfy neither.</p>
     *
     * @param root the parsed document
     * @return whether it should be read as a session
     */
    private static boolean isSessionDocument(JsonNode root) {
        if (!root.isObject()) {
            return false;
        }
        JsonNode id = root.get("sessionId");
        return id != null && id.isTextual() && !id.asText().isBlank()
               && root.hasNonNull("createdAt") && root.get("createdAt").isNumber();
    }

    /**
     * Writes a session to {@code target} without ever leaving a half-written file there.
     *
     * <h2>Why not write straight to it</h2>
     *
     * <p>{@code writeValue} truncates the target and then fills it, so a crash, a kill, or a full
     * disk during that window leaves unparseable JSON in place of the session — and the loader
     * responds to unparseable JSON by starting a fresh session, which is to say by discarding the
     * conversation. The file is written beside the target and moved onto it instead, so a reader
     * sees either the old session or the new one.</p>
     *
     * <h2>Why the temporary file is forced to disk first</h2>
     *
     * <p>A rename is atomic with respect to other readers and says nothing about what has reached
     * the platter. Writing and then renaming without a flush leaves the filesystem free to persist
     * the rename before the data, so after a power loss the session file could be present, current
     * by name, and empty or half-written inside. Forcing the contents out before the move is what
     * makes the rename a choice between two complete files.</p>
     *
     * <h2>Why the permissions</h2>
     *
     * <p>Owner-only, for the same reason {@code config.json} is: this file holds the conversation
     * and the scrollback, which routinely carry file contents, command output and whatever was being
     * discussed. At a typical umask it would otherwise be readable by every local account.</p>
     *
     * @param state  the session
     * @param target where the session belongs
     * @throws IOException when the session could not be written
     */
    void write(SessionState state, File target) throws IOException {
        Path destination = target.toPath();
        Path directory   = destination.getParent();
        Path temporary   = directory == null
                ? Files.createTempFile("session", ".tmp")
                : Files.createTempFile(directory, "session", ".tmp");
        try {
            mapper.writeValue(temporary.toFile(), state);
            forceToDisk(temporary);
            restrictToOwnerOnly(temporary);
            moveOnto(temporary, destination);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static void moveOnto(Path temporary, Path destination) throws IOException {
        try {
            Files.move(temporary, destination,
                       StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            // Some filesystems cannot promise it. A replacing move is still better than
            // truncating the destination and writing into it.
            Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * Makes sure what was written is on the disk and not only in the page cache.
     *
     * <p>Reported rather than raised, like the permissions below it: a filesystem that will not say
     * whether the write has landed is a weaker durability guarantee, not a reason to lose the save
     * that is otherwise complete.</p>
     *
     * @param path the file just written
     */
    private static void forceToDisk(Path path) {
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.WRITE)) {
            channel.force(true);
        } catch (IOException | UnsupportedOperationException | SecurityException e) {
            debug("Could not force " + path + " to disk before replacing the session: "
                  + e.getMessage());
        }
    }

    /** Holds a file at owner read/write, where the filesystem supports saying so. */
    private static void restrictToOwnerOnly(Path path) {
        try {
            if (!Files.getFileStore(path).supportsFileAttributeView(PosixFileAttributeView.class)) {
                return; // Non-POSIX filesystem; access control is handled elsewhere.
            }
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException | IOException e) {
            // Reported rather than raised: failing to tighten permissions must not cost the save.
            debug("Could not restrict permissions on " + path + ": " + e.getMessage());
        }
    }

    private static void debug(String message) {
        DebugLogger.getInstance().debug("SessionStore", message);
    }
}
