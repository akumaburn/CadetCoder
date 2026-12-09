package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.util.ProjectTreeWalk;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Optional;

/**
 * Finding the file a model named without looking.
 *
 * <h2>Why a guess is tried before a walk</h2>
 *
 * <p>A model asked to read {@code UserService.java} usually names the file and not its path, and the
 * path it belongs at follows from the project's shape far more cheaply than from a tree walk. The
 * conventional locations are tried first, then the package a name of that shape conventionally lives
 * in, and the walk is what is left when neither answers.</p>
 *
 * <h2>Why a walk is remembered</h2>
 *
 * <p>The walk covers the project, so what it found, and what it did not, is kept in the run's
 * {@link FileSearchMemory}, which also says when an answer stops being believed.</p>
 *
 * <p>Thread-safe: the only shared state is the run's memory of walks, which is thread-safe.</p>
 */
final class ProjectFileSearch {

    private final LoggingCommandSupport log;
    /** What a walk of the project skips. */
    private final ProjectTreeWalk       treeWalk;
    /** What earlier walks of the run found. */
    private final FileSearchMemory      memory;

    /**
     * @param log      where to record what was looked for and where it turned up
     * @param treeWalk what a walk of the project skips
     * @param memory   what earlier walks of the run found, which this one adds to
     */
    ProjectFileSearch(LoggingCommandSupport log, ProjectTreeWalk treeWalk, FileSearchMemory memory) {
        this.log      = log;
        this.treeWalk = treeWalk;
        this.memory   = memory;
    }

    /**
     * Walks the project for a file of exactly this name.
     *
     * @param fileName the name to look for
     * @return where it is, or {@code null} when the project does not have one
     */
    String locate(String fileName) {
        return locate(fileName, Paths.get("."));
    }

    /**
     * Walks {@code start} for a file of exactly this name, answering from the last walk when that
     * answer can still be true.
     *
     * @param fileName the name to look for
     * @param start    the directory to walk
     * @return where it is, or {@code null} when that directory does not have one
     */
    String locate(String fileName, Path start) {
        String                            key        = start + "|" + fileName;
        Optional<FileSearchMemory.Answer> remembered = memory.recall(key);
        if (remembered.isPresent()) {
            log.logDebug("File Search", "Cache hit for: " + fileName);
            return remembered.get().path();
        }

        log.logDebug("File Search", "Searching for file: " + fileName);
        String result;
        try {
            result = treeWalk.firstFileNamed(start, fileName);
        } catch (IOException e) {
            log.logWarning("File Search",
                    "Error searching for file: " + fileName + " - " + e.getMessage());
            // Cache the failure too, so a broken search is not repeated for every mention.
            memory.remember(key, null);
            return null;
        }
        memory.remember(key, result);
        log.logDebug("File Search", result != null
                                    ? "Found file at: " + result
                                    : "File not found: " + fileName);
        return result;
    }

    /**
     * Where a file of this name most likely lives.
     *
     * @param fileName the bare filename
     * @return a path that exists, the walk's answer, or the name itself when nothing is found -- so
     *         the command that runs next fails with a specific error rather than a vague one
     */
    String likelyPath(String fileName) {
        if (fileName == null || fileName.isEmpty()) {
            return null;
        }

        try {
            if (fileName.endsWith(".java")) {
                return javaPath(fileName);
            }
            String byExtension = conventionalPath(fileName);
            return byExtension != null ? byExtension : searchedOrAsIs(fileName);
        } catch (InvalidPathException e) {
            log.logWarning("Path Resolution",
                    "Error resolving path for " + fileName + ": " + e.getMessage());
            return fileName;
        }
    }

    /** The walk's answer, or the name itself when the walk finds nothing. */
    private String searchedOrAsIs(String fileName) {
        String searched = locate(fileName);
        if (searched != null) {
            log.logDebug("Path Resolution", "Found file by searching: " + searched);
            return searched;
        }
        log.logWarning("Path Resolution",
                "Could not resolve path for: " + fileName + ", returning as is");
        return fileName;
    }

    /** Source roots, then the package a name of this shape conventionally lives in, then the walk. */
    private String javaPath(String fileName) {
        String direct = firstThatExists("Found file at: ",
                Paths.get("src/main/java").resolve(fileName),
                Paths.get("src/test/java").resolve(fileName),
                Paths.get("src/main/kotlin").resolve(fileName),
                Paths.get("src/test/kotlin").resolve(fileName),
                Paths.get("app/src/main/java").resolve(fileName),   // Android
                Paths.get("app/src/test/java").resolve(fileName),   // Android
                Paths.get(".").resolve(fileName));
        if (direct != null) {
            return direct;
        }
        String inPackage = inConventionalPackage(fileName);
        return inPackage != null ? inPackage : searchedOrAsIs(fileName);
    }

    /** The file under a package its name suggests, such as {@code service/} for a service. */
    private String inConventionalPackage(String fileName) {
        String baseName = fileName.substring(0, fileName.lastIndexOf('.'));
        for (String pkg : PACKAGE_NAMES) {
            String lower = baseName.toLowerCase();
            if (!lower.contains(pkg) && !lower.endsWith(pkg)) {
                continue;
            }
            String inPackage = firstThatExists("Found file in package " + pkg + ": ",
                    Paths.get("src/main/java").resolve(pkg).resolve(fileName),
                    Paths.get("src/test/java").resolve(pkg).resolve(fileName),
                    Paths.get("src/main/kotlin").resolve(pkg).resolve(fileName),
                    Paths.get("src/test/kotlin").resolve(pkg).resolve(fileName));
            if (inPackage != null) {
                return inPackage;
            }
        }
        return null;
    }

    /** Package names a class is conventionally filed under, matched against its own name. */
    private static final String[] PACKAGE_NAMES = {
            "service", "services",
            "controller", "controllers",
            "model", "models", "entity", "entities",
            "repository", "repositories", "dao",
            "util", "utils", "helper", "helpers",
            "config", "configuration",
            "exception", "exceptions"
    };

    /** Where a file of a non-source kind conventionally lives, or {@code null} for kinds with none. */
    private String conventionalPath(String fileName) {
        if (endsWithAny(fileName, ".properties", ".xml", ".yml", ".yaml", ".json", ".conf")) {
            return firstThatExists("Found config file at: ",
                    Paths.get("src/main/resources").resolve(fileName),
                    Paths.get("src/test/resources").resolve(fileName),
                    Paths.get("config").resolve(fileName),
                    Paths.get(".").resolve(fileName));
        }
        if (endsWithAny(fileName, ".html", ".css", ".js", ".jsx", ".ts", ".tsx")) {
            return firstThatExists("Found web file at: ",
                    Paths.get("src/main/resources/static").resolve(fileName),
                    Paths.get("src/main/resources/public").resolve(fileName),
                    Paths.get("src/main/resources/templates").resolve(fileName),
                    Paths.get("public").resolve(fileName),
                    Paths.get("static").resolve(fileName),
                    Paths.get("web").resolve(fileName),
                    Paths.get("webapp").resolve(fileName),
                    Paths.get(".").resolve(fileName));
        }
        if (endsWithAny(fileName, ".md", ".txt", ".rst")) {
            return firstThatExists("Found documentation file at: ",
                    Paths.get("docs").resolve(fileName),
                    Paths.get("doc").resolve(fileName),
                    Paths.get(".").resolve(fileName));
        }
        return null;
    }

    /** The first of these that is really there, reported under {@code found}. */
    private String firstThatExists(String found, Path... candidates) {
        for (Path candidate : candidates) {
            if (Files.exists(candidate)) {
                log.logDebug("Path Resolution", found + candidate);
                return candidate.toString();
            }
        }
        return null;
    }

    private static boolean endsWithAny(String fileName, String... extensions) {
        for (String extension : extensions) {
            if (fileName.endsWith(extension)) {
                return true;
            }
        }
        return false;
    }
}
