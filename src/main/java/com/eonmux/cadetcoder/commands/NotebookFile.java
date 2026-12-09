package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.context.FilePathResolver;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.AtomicFileWrite;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * A Jupyter notebook on disk, as {@code notebookread} and {@code notebookedit} reach it: finding the
 * file a caller named, reading its JSON, and writing it back.
 *
 * <p>Stateless apart from a configured {@link ObjectMapper}, which is safe to share between
 * threads, so this class is safe to use from any thread.</p>
 */
final class NotebookFile {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private NotebookFile() {
    }

    /**
     * The notebook file a path names, resolved from the working directory.
     *
     * <p>When the path names no file but resembles some, the person is shown why and chooses among
     * them.</p>
     *
     * @param given    the path as the caller wrote it
     * @param resolver finds the file a path means, offering near matches when there is none
     * @return the file, or {@code null} when there is none and no alternative was chosen, having
     *         said why
     */
    static Path locate(String given, FilePathResolver resolver) {
        Path                          currentDir = Paths.get(System.getProperty("user.dir"));
        FilePathResolver.ResolvedPath resolved   = resolver.resolve(given, currentDir);
        if (resolved.exists()) {
            return resolved.getPath();
        }
        OutputFormatter.printError(resolved.getErrorMessage());
        return resolved.hasAlternatives() ? resolved.selectFromAlternatives() : null;
    }

    /**
     * A notebook's JSON.
     *
     * @param path the notebook file
     * @return its parsed contents; a missing node when the file is empty
     * @throws IOException when the file cannot be read or does not hold JSON
     */
    static JsonNode read(Path path) throws IOException {
        return MAPPER.readTree(Files.readString(path));
    }

    /**
     * Replaces a notebook file's contents with {@code notebook}, pretty-printed, without ever
     * leaving a half-written file behind.
     *
     * @param path     the notebook file
     * @param notebook what it should hold afterwards
     * @throws IOException when the file cannot be written, in which case it is untouched
     */
    static void write(Path path, JsonNode notebook) throws IOException {
        AtomicFileWrite.writeString(path, MAPPER.writerWithDefaultPrettyPrinter()
                                                .writeValueAsString(notebook));
    }
}
