package com.eonmux.cadetcoder.context;

import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.io.IOException;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.List;

/**
 * The project context the nearest CADET.md gives, and the files it names.
 *
 * <p>Read when it is built, which says what it loaded; the composition root builds it the first
 * time a prompt or the {@code context} command needs it.</p>
 *
 * <p>Thread-safe: the shell and prompt building read it while commands reload or clear it, and
 * every read and write of its state holds this object's monitor.</p>
 */
public final class ProjectContext {
    private static final String         CADET_MD = "CADET.md";

    /** What {@link #createDefaultContextFile()} writes. */
    private static final String DEFAULT_CONTENT = """
            # Project Context for CadetCoder

            ## Project Overview
            [Describe your project here]

            ## Key Architecture Decisions
            - [List important architectural choices]

            ## Coding Standards
            - [Define coding standards and conventions]

            ## Important Files
            @include src/main/java/Main.java
            @include README.md

            ## Development Guidelines
            - [Add development guidelines]

            ## Testing Strategy
            - [Describe testing approach]

            ## Notes for AI Assistant
            - [Add any specific instructions for the AI]
            """;

    /** How many directories above the working directory a CADET.md is looked for. */
    private static final int            PARENT_SEARCH_DEPTH = 3;

    private       String       projectContext = "";
    private final List<String> contextFiles   = new ArrayList<>();

    /** Reads the project context from the nearest CADET.md, starting at the working directory. */
    public ProjectContext() {
        loadProjectContext();
    }

    /**
     * Loads the project context from the nearest CADET.md, starting at the working directory.
     */
    private void loadProjectContext() {
        Path workingDir = Paths.get(System.getProperty("user.dir"));

        if (loadFrom(workingDir, workingDir)) {
            return;
        }
        Path candidate = workingDir;
        for (int level = 0; level < PARENT_SEARCH_DEPTH; level++) {
            candidate = candidate.getParent();
            if (candidate == null || loadFrom(candidate, workingDir)) {
                return;
            }
        }
    }

    /**
     * Reads the CADET.md in one directory, if there is one.
     *
     * <p>One method for every directory searched, so a parent's CADET.md is the project context
     * rather than a lesser case of it: a read failure is reported the same way wherever the file
     * is, and the file's own directives are resolved against the directory that declares them, so
     * a project opened from a subdirectory includes what its CADET.md asks for.</p>
     *
     * @param directory  the directory to look in
     * @param workingDir the directory that paths are reported relative to
     * @return {@code true} when the context was loaded and the search is over
     */
    private boolean loadFrom(Path directory, Path workingDir) {
        Path cadetFile = directory.resolve(CADET_MD);
        if (!Files.exists(cadetFile)) {
            return false;
        }
        String shown = displayPath(workingDir, cadetFile);
        try {
            projectContext = Files.readString(cadetFile);
        } catch (IOException e) {
            OutputFormatter.printWarning("Failed to read " + shown + ": " + e.getMessage());
            return false;
        }
        contextFiles.add(shown);
        OutputFormatter.printSuccess("Loaded project context from " + shown);
        parseContextFile(projectContext, directory, workingDir);
        return true;
    }

    /**
     * Names a file the way it is most useful to read: relative to the working directory when it
     * lies inside it, and in full when it does not.
     *
     * <p>A relative path only says anything about a file underneath the directory it is relative
     * to. A file found in a parent directory, named relative to the working directory, would read
     * as the working directory's own CADET.md -- the file that had just been found missing rather
     * than the one that was read -- and {@code context show} would list it as the source.</p>
     */
    private static String displayPath(Path workingDir, Path file) {
        Path absolute = file.toAbsolutePath().normalize();
        Path base     = workingDir.toAbsolutePath().normalize();
        return absolute.startsWith(base) ? base.relativize(absolute).toString() : absolute.toString();
    }

    /**
     * Records the files a context file asks for with {@code @include} or {@code @file}.
     *
     * @param content    the context file's text
     * @param baseDir    the directory the context file was read from, which relative directives are
     *                   resolved against
     * @param workingDir the directory that paths are reported relative to
     */
    private void parseContextFile(String content, Path baseDir, Path workingDir) {
        for (String rawLine : content.split("\n")) {
            String line = rawLine.trim();

            if (!line.startsWith("@include ") && !line.startsWith("@file ")) {
                continue;
            }
            String fileName = line.substring(line.indexOf(' ') + 1).trim();
            if (fileName.isEmpty()) {
                continue;
            }
            Path filePath = Paths.get(fileName);
            if (!filePath.isAbsolute()) {
                filePath = baseDir.resolve(fileName);
            }

            if (Files.exists(filePath)) {
                contextFiles.add(displayPath(workingDir, filePath));
            } else {
                // Reported rather than dropped: the directive is the user asking for a file to be
                // part of what the model is told, and an omission made in silence is
                // indistinguishable from the file having been included.
                OutputFormatter.printWarning(
                        CADET_MD + " includes " + fileName + ", which does not exist");
            }
        }
    }

    /**
     * Create a default CADET.md file.
     *
     * @return {@code true} if a new file was written, {@code false} if a CADET.md already existed
     * and was therefore left untouched.
     */
    public static boolean createDefaultContextFile() throws IOException {
        Path cadetFile = Paths.get(System.getProperty("user.dir")).resolve(CADET_MD);

        if (Files.exists(cadetFile)) {
            OutputFormatter.printWarning(CADET_MD + " already exists");
            return false;
        }

        Files.writeString(cadetFile, DEFAULT_CONTENT);
        OutputFormatter.printSuccess("Created " + CADET_MD + " with default template");
        return true;
    }

    /**
     * Get the project context
     */
    public synchronized String getProjectContext() {
        return projectContext;
    }

    /**
     * Get list of context files
     */
    public synchronized List<String> getContextFiles() {
        return new ArrayList<>(contextFiles);
    }

    /**
     * Check if project context is available
     */
    public synchronized boolean hasProjectContext() {
        return !projectContext.isEmpty();
    }

    /**
     * Reload project context.
     *
     * <p>Synchronized because it mutates the state every reader shares; callers on
     * different threads (e.g. the CLI vs. prompt building) must not observe a half-cleared context.
     */
    public synchronized void reload() {
        projectContext = "";
        contextFiles.clear();
        loadProjectContext();
    }

    /**
     * Forget the currently loaded project context without re-reading any file from disk.
     *
     * <p>After this call {@link #hasProjectContext()} returns {@code false} and
     * {@link #getProjectContext()} returns an empty string until the next {@link #reload()}.
     * Synchronized for the same reason as {@link #reload()}: it mutates shared state.
     */
    public synchronized void clear() {
        projectContext = "";
        contextFiles.clear();
    }
}