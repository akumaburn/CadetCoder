package com.eonmux.cadetcoder.logging;

import com.eonmux.cadetcoder.util.OwnerOnlyFile;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.BufferedWriter;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.Set;

/**
 * The files one session's log is written to: the readable log, and the JSON copy beside it when
 * the configuration asks for one.
 *
 * <p>Thread-safe: writes and the close are serialised on this object, so the thread that shuts the
 * logger down cannot close a file under a writer thread that has not yet stopped.</p>
 */
final class SessionLogFiles {

    private static final DateTimeFormatter TIMESTAMP_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");

    /**
     * The version of the on-disk shape, which readers key off.
     *
     * <p>Raised to 2 because the shape changed: the file is now JSON Lines rather than a
     * pretty-printed header followed by pretty-printed objects, which was neither one JSON document
     * nor a document per line and therefore could not be parsed by anything at all -- including the
     * tools it exists for.</p>
     */
    private static final String LOG_FORMAT_VERSION = "2.0";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Path         readablePath;
    private final Path         structuredPath;
    private       BoundedLog   readable;
    private       BoundedLog   structured;

    private SessionLogFiles(Path readablePath, Path structuredPath) {
        this.readablePath   = readablePath;
        this.structuredPath = structuredPath;
    }

    /**
     * Opens the files a new session's log is written to, and starts the JSON copy with its header.
     *
     * @param stem     the directory and the file name both files share, without an extension
     * @param session  the session's id and the moment it started
     * @param settings what the configuration asks of the log
     * @return the open files
     * @throws IOException if a file cannot be opened or the header cannot be written
     */
    static SessionLogFiles open(Path stem, SessionStart session, SessionLogSettings settings)
            throws IOException {
        String          name  = stem.getFileName().toString();
        SessionLogFiles files = new SessionLogFiles(stem.resolveSibling(name + ".log"),
                settings.structured() ? stem.resolveSibling(name + ".json") : null);
        files.readable = openRestricted(files.readablePath, settings.maxBytes());
        if (files.structuredPath != null) {
            files.structured = openRestricted(files.structuredPath, settings.maxBytes());
            files.structured.write(files.header(session), files::structuredClosingNotice);
        }
        return files;
    }

    /**
     * A session's identity and start, as the JSON copy's header records it.
     *
     * @param sessionId the session's id
     * @param startTime when it started, in milliseconds since the epoch
     */
    record SessionStart(String sessionId, long startTime) {
    }

    /**
     * The first line of the JSON copy, in the same one-object-per-line form as everything after
     * it. See {@link BoundedLog} for why the file is JSON Lines rather than one pretty-printed
     * object.
     */
    private String header(SessionStart session) throws JsonProcessingException {
        ObjectNode logHeader = objectMapper.createObjectNode();
        logHeader.put(LegacySessionLogs.LOG_TYPE_FIELD, "session");
        logHeader.put("version", LOG_FORMAT_VERSION);
        logHeader.put("sessionId", session.sessionId());
        logHeader.put("startTime", session.startTime());
        logHeader.put("startTimeFormatted", LocalDateTime.now().format(TIMESTAMP_FORMAT));
        return objectMapper.writeValueAsString(logHeader);
    }

    /**
     * Opens a log file that exists before anything is written into it, readable by its owner alone.
     *
     * <h2>Why these files are restricted and the umask is not trusted</h2>
     *
     * <p>{@code config.json} and {@code session.json} are both made owner-only because of what is
     * in them, and what is in them is also in here: this logger is handed every line a command
     * prints, the whole of every prompt and the whole of every request payload. Created through a
     * bare {@code FileWriter} they arrived at whatever the umask allowed, which on a great many
     * machines is world-readable -- so the most revealing file of the three was the only one any
     * local account could read.</p>
     *
     * <p>The file is brought into existence with the permissions already on it rather than narrowed
     * afterwards, because a umask can only take permissions away: there is then no moment at which
     * the file exists, holds a prompt, and is readable by everyone.</p>
     *
     * @param file     where the log belongs
     * @param maxBytes the bound the file is held to
     * @return the writer to use
     * @throws IOException if the file cannot be opened
     */
    private static BoundedLog openRestricted(Path file, long maxBytes) throws IOException {
        String unprotected = OwnerOnlyFile.createOwnerOnly(file);
        if (unprotected != null) {
            StandardError.printLine("Failed to create " + file + " restricted to this account - it holds "
                                 + "prompts, file contents and command output and may be readable by "
                                 + "other users: " + unprotected);
        }
        return new BoundedLog(new PrintWriter(new BufferedWriter(
                new FileWriter(file.toFile(), StandardCharsets.UTF_8, true))), maxBytes);
    }

    /**
     * Writes one entry to each open file. A failure to render the JSON form is reported and the
     * entry left out of that file.
     *
     * @param entry what to write down
     */
    synchronized void write(SessionLogEntry entry) {
        try {
            if (readable != null) {
                readable.write(String.format("[%s] %s", entry.timestamp().format(TIMESTAMP_FORMAT),
                                             SessionLogLine.from(entry)),
                               SessionLogFiles::readableClosingNotice);
            }
            if (structured != null) {
                structured.write(objectMapper.writeValueAsString(jsonOf(entry)),
                                 this::structuredClosingNotice);
            }
        } catch (JsonProcessingException e) {
            StandardError.printLine("Failed to write session log entry: " + e.getMessage());
        }
    }

    /** @return the entry as one JSON object */
    private ObjectNode jsonOf(SessionLogEntry entry) {
        ObjectNode jsonEntry = objectMapper.createObjectNode();
        jsonEntry.put("sequence", entry.sequence());
        jsonEntry.put("timestamp", entry.timestamp().format(TIMESTAMP_FORMAT));
        jsonEntry.put("type", entry.type().name());
        jsonEntry.put("source", entry.source());
        jsonEntry.put("message", entry.message());

        if (!entry.metadata().isEmpty()) {
            ObjectNode metadataNode = objectMapper.createObjectNode();
            entry.metadata().forEach(metadataNode::put);
            jsonEntry.set("metadata", metadataNode);
        }

        SessionLogEntry.LoggedFailure failure = entry.failure();
        if (failure != null) {
            ObjectNode exceptionNode = objectMapper.createObjectNode();
            exceptionNode.put("class", failure.type());
            exceptionNode.put("message", failure.message());
            exceptionNode.put("stackTrace", failure.stackTrace());
            jsonEntry.set("exception", exceptionNode);
        }
        return jsonEntry;
    }

    /** What the readable log says, in its own form, when it has no room left. */
    private static String readableClosingNotice(long megabytes) {
        return String.format("[%s] This session log has reached logging.maxSessionLogSize (%d MB); "
                             + "nothing further is recorded in it.",
                             LocalDateTime.now().format(TIMESTAMP_FORMAT), megabytes);
    }

    /** The same, as one more line of JSON, so the file stays readable by whatever parses it. */
    private String structuredClosingNotice(long megabytes) {
        ObjectNode closing = objectMapper.createObjectNode();
        closing.put("timestamp", LocalDateTime.now().format(TIMESTAMP_FORMAT));
        closing.put("type", LogEntryType.ERROR.name());
        closing.put("source", "SessionLogger");
        closing.put("message", "This session log has reached logging.maxSessionLogSize ("
                               + megabytes + " MB); nothing further is recorded in it.");
        return closing.toString();
    }

    /** Closes both files; nothing is written after this. */
    synchronized void close() {
        if (readable != null) {
            readable.close();
            readable = null;
        }
        if (structured != null) {
            structured.close();
            structured = null;
        }
    }

    /** @return the readable log */
    Path readablePath() {
        return readablePath;
    }

    /** @return the JSON copy, or {@code null} when none is written */
    Path structuredPath() {
        return structuredPath;
    }

    /** @return the files of this session, which retention must leave alone */
    Set<Path> paths() {
        Set<Path> paths = new HashSet<>();
        paths.add(readablePath);
        if (structuredPath != null) {
            paths.add(structuredPath);
        }
        return paths;
    }
}
