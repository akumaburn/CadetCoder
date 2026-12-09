package com.eonmux.cadetcoder.harness.belief;

import com.eonmux.cadetcoder.harness.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The belief log on disk: one event per line, appended and never rewritten.
 *
 * <p>Not thread-safe; the store that owns it is used by one run at a time.</p>
 */
final class BeliefLog {

    private final Path path;

    /**
     * Opens the log, creating its directory if it does not exist.
     *
     * @param path where the log is written
     * @throws BeliefStoreException if the directory cannot be created
     */
    BeliefLog(Path path) {
        this.path = path;
        try {
            Path parent = path.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
        } catch (IOException e) {
            throw new BeliefStoreException("cannot create the directory for the belief log at "
                                           + path, e);
        }
    }

    /** Where the log is written. */
    Path path() {
        return path;
    }

    /**
     * Writes one event at the end of the log.
     *
     * @param event what happened
     * @throws BeliefStoreException if the log cannot be written
     */
    void append(BeliefEvent event) {
        try {
            Files.writeString(path, Json.canonical(event.toValue()) + System.lineSeparator(),
                              StandardCharsets.UTF_8,
                              StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new BeliefStoreException("cannot append to the belief log at " + path, e);
        }
    }

    /**
     * Hands every event already in the log to {@code apply}, oldest first.
     *
     * <p>An event that cannot be read, or that {@code apply} refuses with an
     * {@link IllegalArgumentException}, stops the replay with the number of its line.</p>
     *
     * @param apply what to do with each event
     * @throws BeliefStoreException if the log cannot be read or a line does not apply
     */
    void replay(Consumer<BeliefEvent> apply) {
        if (!Files.exists(path)) {
            return;
        }
        List<String> lines = lines();
        for (int i = 0; i < lines.size(); i++) {
            int number = i + 1;
            try {
                apply.accept(read(lines.get(i)));
            } catch (IllegalArgumentException e) {
                throw new BeliefStoreException("belief log line " + number + " cannot be applied: "
                                               + e.getMessage(), e);
            }
        }
    }

    private List<String> lines() {
        try {
            return Files.readAllLines(path, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new BeliefStoreException("cannot read the belief log at " + path, e);
        }
    }

    private static BeliefEvent read(String line) {
        if (line.isBlank()) {
            throw new IllegalArgumentException("the line is blank; the log is torn");
        }
        if (!(Json.parse(line) instanceof Map<?, ?> value)) {
            throw new IllegalArgumentException("the line is not a record");
        }
        return BeliefEvent.fromValue(value);
    }
}
