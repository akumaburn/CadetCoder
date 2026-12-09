package com.eonmux.cadetcoder.git;

import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.io.File;
import java.io.IOException;
import java.util.Optional;

/**
 * The repository the tool is running in, opened where it can be and left out where it cannot.
 *
 * <p>Git is optional to every command but the git ones, so a directory that is not a repository
 * that can be opened, for whatever reason, is reported and left out rather than treated as a
 * failure of the run.</p>
 *
 * <p>Thread-safe: it holds no state; each call opens the repository anew.</p>
 */
public final class WorkingDirectoryRepository {

    private WorkingDirectoryRepository() {
    }

    /**
     * Opens the repository the tool is running in, or says why it cannot.
     *
     * <p>JGit reports a directory it cannot read as a repository with argument and state
     * exceptions as well as I/O ones, and each means the same thing to the run.</p>
     *
     * @return the repository, or empty when it could not be opened; the reason has been printed
     */
    public static Optional<GitIntegration> open() {
        return open(new File("."));
    }

    /**
     * Opens the repository in a named directory, or says why it cannot.
     *
     * @param projectDir the directory holding the {@code .git} directory
     * @return the repository, or empty when it could not be opened; the reason has been printed
     */
    public static Optional<GitIntegration> open(File projectDir) {
        try {
            return Optional.of(new GitIntegration(projectDir));
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            OutputFormatter.printError("Git integration failed to initialize: " + e.getMessage());
            return Optional.empty();
        }
    }
}
