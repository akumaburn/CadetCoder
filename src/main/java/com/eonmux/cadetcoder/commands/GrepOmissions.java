package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.logging.SecurityOutcome;
import com.eonmux.cadetcoder.security.SecurityValidator;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * What a search did not read as it stood, and saying so once it has finished.
 *
 * <h2>Why what was missed is said out loud</h2>
 *
 * <p>A search that quietly omits a file gives an answer nobody can tell apart from an honest miss.
 * A file that is not valid UTF-8, one that could not be opened, a directory that could not be
 * listed, a directory the walk never descended into because it is hidden or excluded, a file the
 * credential denylist refused, a file that resolves somewhere this tool does not read from -- each
 * is reported once, after the results, so a single problem file cannot flood the output and a
 * refusal never displaces the matches themselves.</p>
 */
final class GrepOmissions {

    /** How many names one summary line lists before it starts counting instead. */
    private static final int MAX_REPORTED_FILE_NAMES = 5;

    private final List<Path> lossilyDecodedFiles    = new ArrayList<>();
    private final List<Path> unsearchableFiles      = new ArrayList<>();
    private final List<Path> unsearchableDirs       = new ArrayList<>();
    private final List<Path> prunedDirs             = new ArrayList<>();
    private final List<Path> refusedCredentialFiles = new ArrayList<>();
    private final List<Path> refusedUnsafePaths     = new ArrayList<>();

    /** The run's file rules, which say whether a refused file can be read with its values hidden. */
    private final SecurityValidator validator;

    /** @param validator the run's file rules, which say whether a refused file can be read masked */
    GrepOmissions(SecurityValidator validator) {
        this.validator = validator;
    }

    /** Records a file whose content is not valid UTF-8 and was re-read with replacement characters. */
    void decodedLossily(Path file) {
        lossilyDecodedFiles.add(file);
    }

    /** Records a file in scope that could not be searched at all. */
    void unsearchableFile(Path file) {
        unsearchableFiles.add(file);
    }

    /** Records a directory in scope that could not be listed, or not listed to the end. */
    void unsearchableDirectory(Path dir) {
        unsearchableDirs.add(dir);
    }

    /**
     * Records a directory the walk did not descend into because it is hidden or excluded.
     *
     * <p>Not a failure, which is why it is kept apart from the two lists above -- but an omission
     * all the same, and the one a caller is least likely to guess at, since nothing about
     * {@code --include "**}{@code /*.yml"} suggests that {@code .github} was never entered.</p>
     */
    void prunedDirectory(Path dir) {
        prunedDirs.add(dir);
    }

    /** Records a file skipped because it holds credentials, whatever the globs said. */
    void refusedCredentialFile(Path file) {
        refusedCredentialFiles.add(file);
    }

    /** Records a file skipped because what it resolves to is not somewhere this tool reads from. */
    void refusedUnsafePath(Path file) {
        refusedUnsafePaths.add(file);
    }

    /**
     * Says what was missed: at most one line for each thing the walk could not read, then one for
     * each kind of file the security rules kept the search out of.
     *
     * @param log where each omission is also recorded
     */
    void report(LoggingCommandSupport log) {
        reportLossilyDecoded(log);
        reportUnsearchableFiles(log);
        reportUnsearchableDirectories(log);
        // Last of the four, because it is the only one that is a decision rather than a failure.
        // It is still an omission: a caller who greps for a workflow and is told "No matches found"
        // has no way to tell that from a project whose .github directory was never entered, and the
        // line ends by saying what to type to enter it.
        reportPruned(log);
        reportCredentialFiles(log);
        reportUnsafePaths(log);
    }

    private void reportLossilyDecoded(LoggingCommandSupport log) {
        int count = lossilyDecodedFiles.size();
        if (count == 0) {
            return;
        }
        log.logDataProcessing("search", "files decoded with replacement characters", count, 0);
        OutputFormatter.printWarning(String.format(
                "%d file%s not valid UTF-8, decoded with replacement characters: %s",
                count, count == 1 ? " is" : "s are", names(lossilyDecodedFiles)));
    }

    private void reportUnsearchableFiles(LoggingCommandSupport log) {
        int count = unsearchableFiles.size();
        if (count == 0) {
            return;
        }
        log.logDataProcessing("search", "files skipped after read errors", count, 0);
        OutputFormatter.printWarning(String.format(
                "%d file%s could not be read and %s skipped: %s",
                count, count == 1 ? "" : "s", count == 1 ? "was" : "were", names(unsearchableFiles)));
    }

    private void reportUnsearchableDirectories(LoggingCommandSupport log) {
        int count = unsearchableDirs.size();
        if (count == 0) {
            return;
        }
        log.logDataProcessing("search", "directories skipped after read errors", count, 0);
        OutputFormatter.printWarning(String.format(
                "%d director%s could not be read and %s not searched: %s",
                count, count == 1 ? "y" : "ies", count == 1 ? "was" : "were", names(unsearchableDirs)));
    }

    private void reportPruned(LoggingCommandSupport log) {
        int count = prunedDirs.size();
        if (count == 0) {
            return;
        }
        log.logDataProcessing("search", "directories not descended into", count, 0);
        OutputFormatter.printWarning(String.format(
                "%d director%s hidden or excluded and %s not searched: %s "
                + "(name one in --include to search it anyway)",
                count, count == 1 ? "y is" : "ies are", count == 1 ? "was" : "were", names(prunedDirs)));
    }

    /**
     * Says which files the credential rule kept this search out of.
     *
     * <p>{@code read} and {@code ls} say what they will not show, so this says so too -- the
     * omission is exactly the one a person would want to know about. A skipped dotenv file is one
     * {@code read} shows with its values hidden, and the warning says so. Two rules, and so two lines,
     * because they answer different questions: one file holds credentials, the other resolves
     * somewhere this tool does not read from at all.</p>
     */
    private void reportCredentialFiles(LoggingCommandSupport log) {
        int count = refusedCredentialFiles.size();
        if (count == 0) {
            return;
        }
        log.logSecurityEvent("GREP_ACCESS_DENIED",
                             "Credential files skipped: " + names(refusedCredentialFiles), SecurityOutcome.BLOCKED);
        OutputFormatter.printWarning(String.format("%d credential file%s skipped: %s", count,
                                                   count == 1 ? " was" : "s were",
                                                   names(refusedCredentialFiles)));
        if (refusedCredentialFiles.stream().anyMatch(path -> validator.isReadMasked(path.toString()))) {
            OutputFormatter.printInfo("'read' shows a .env file with its values hidden, so "
                                      + "the names it sets can be seen.");
        }
    }

    private void reportUnsafePaths(LoggingCommandSupport log) {
        int count = refusedUnsafePaths.size();
        if (count == 0) {
            return;
        }
        log.logSecurityEvent("GREP_ACCESS_DENIED",
                             "Paths outside what a search may read skipped: " + names(refusedUnsafePaths), SecurityOutcome.BLOCKED);
        OutputFormatter.printWarning(String.format(
                "%d file%s skipped because %s outside what a search may read: %s",
                count, count == 1 ? "" : "s", count == 1 ? "it resolves" : "they resolve",
                names(refusedUnsafePaths)));
    }

    /**
     * A bounded, comma-separated list of file names, relative to the current directory where
     * possible. At most {@link #MAX_REPORTED_FILE_NAMES} are listed; any remainder is a count.
     */
    private static String names(List<Path> files) {
        Path          currentDir = Paths.get(".").toAbsolutePath().normalize();
        StringBuilder names      = new StringBuilder();
        int           shown      = Math.min(files.size(), MAX_REPORTED_FILE_NAMES);

        for (int i = 0; i < shown; i++) {
            if (i > 0) {
                names.append(", ");
            }
            names.append(forDisplay(files.get(i), currentDir));
        }
        if (files.size() > shown) {
            names.append(", and ").append(files.size() - shown).append(" more");
        }
        return names.toString();
    }

    /** The path relative to the current directory, or the absolute path when they share no root. */
    private static String forDisplay(Path file, Path currentDir) {
        try {
            return currentDir.relativize(file.toAbsolutePath()).toString();
        } catch (IllegalArgumentException e) {
            return file.toString();
        }
    }
}
