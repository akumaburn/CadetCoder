package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.security.Safeguards;
import com.eonmux.cadetcoder.security.SecurityValidator;
import com.eonmux.cadetcoder.security.WritePathPolicy;

import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Turning what a caller typed into a file this tool is allowed to touch.
 *
 * <h2>Why the rule is asked for once rather than copied</h2>
 *
 * <p>Every command that opens a file asks the same two questions: where does this path point, and
 * may this run go there. {@code read} answers them at length and correctly, and a command that
 * answered them again in its own words would be a second rule that can drift from the first, which
 * is a way to reach what {@code read} refuses.</p>
 *
 * <p>{@link SecurityValidator#isFileAccessAllowed} is the rule. It covers path traversal, the
 * project boundary, system paths and the credential denylist together.</p>
 */
final class ProjectFile {

    private ProjectFile() {
    }

    /**
     * Where a path points, from wherever this run started.
     *
     * @param given the path as the caller wrote it
     * @return the absolute, normalised path, or {@code null} when nothing was named
     */
    static Path at(String given) {
        if (given == null || given.isBlank()) {
            return null;
        }
        Path named = Paths.get(given.trim());
        return named.isAbsolute()
               ? named.normalize()
               : Paths.get(System.getProperty("user.dir")).resolve(named).normalize();
    }

    /**
     * Why this run may not touch a file.
     *
     * <p>A file the rules refuse is put to the person first, inside a model's action; see
     * {@link FileQuestion#allowsReadingDuring}.</p>
     *
     * @param command   the command about to open it, as the person sees it named; {@code null}
     *                  asks nobody
     * @param file       the resolved path
     * @param safeguards the run's safety policy, whose file rules are asked
     * @return a sentence saying why, or {@code null} when it may
     */
    static String reasonNotToTouch(String command, Path file, Safeguards safeguards) {
        if (file == null) {
            return "No file was named.";
        }
        SecurityValidator validator = safeguards.rules();
        String            path      = file.toString();
        if (validator.isFileAccessAllowed(path)) {
            return null;
        }
        if (command != null
            && new FileQuestion(safeguards).allowsReadingDuring(
                    command, file, validator.whyFileIsHeld(path),
                    () -> validator.isFileAccessAllowed(path))
            && validator.isFileAccessAllowed(path)) {
            return null;
        }
        return refusedBySettings(file);
    }

    private static String refusedBySettings(Path file) {
        return "Access to " + file + " is not allowed by the current security settings.";
    }

    /**
     * Why this run may not create, change or remove a file.
     *
     * <p>Stricter than {@link #reasonNotToTouch}: {@link WritePathPolicy} keeps writes inside the
     * working directory even when {@code security.allowOutsideProject} lets a run read beyond it.
     * {@code write} and {@code edit} already apply that rule, and a command that changes files
     * without it would be a way round them.</p>
     *
     * <p>{@link WritePathPolicy} asks the file rules first. A file either refuses is put to the
     * person first, inside a model's action; see {@link FileQuestion#decideWrite}.</p>
     *
     * @param command    the command about to write it, as the person sees it named; {@code null}
     *                   asks nobody
     * @param file       the resolved path
     * @param safeguards the run's safety policy, whose write rules are asked
     * @return a sentence saying why, or {@code null} when it may
     */
    static String reasonNotToWrite(String command, Path file, Safeguards safeguards) {
        if (file == null) {
            return "No file was named.";
        }
        WritePathPolicy.Decision decision = new FileQuestion(safeguards).decideWrite(command, file);
        if (decision.isAllowed()) {
            return null;
        }
        return decision == WritePathPolicy.Decision.DENIED_BY_POLICY
               ? refusedBySettings(file)
               : WritePathPolicy.reasonFor(decision, file);
    }
}
