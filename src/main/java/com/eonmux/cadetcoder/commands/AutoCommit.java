package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.GitConfig;
import com.eonmux.cadetcoder.git.CommitMessage;
import com.eonmux.cadetcoder.git.GitIntegration;
import org.eclipse.jgit.api.errors.GitAPIException;

import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * The commit a file-changing command records after it has written, when the user turned
 * auto-commit on.
 *
 * <h2>Why everything is committed rather than what is staged</h2>
 *
 * <p>Nobody chose an index here. Committing one nobody filled recorded an empty change while the
 * edit the commit was meant to preserve stayed in the working tree, so the whole tree is staged
 * and committed.</p>
 *
 * <p>Immutable; the settings it holds are the run's own, read at each commit.</p>
 */
public final class AutoCommit {

    /** Whether to commit, and the message template. */
    private final GitConfig            settings;
    /** The repository the project lives in, opened on first use; empty when it cannot be. */
    private final Supplier<Optional<GitIntegration>> repository;
    /** The moment a commit message's {@code {date}} and {@code {time}} name. */
    private final Clock                clock;

    /**
     * @param settings   the git settings: whether to commit, and the message template
     * @param repository the repository the project lives in, opened on first use; empty when the
     *                   working directory is not a repository that can be opened
     * @param clock      the moment a commit message's {@code {date}} and {@code {time}} name
     */
    public AutoCommit(GitConfig settings, Supplier<Optional<GitIntegration>> repository,
                      Clock clock) {
        this.settings   = Objects.requireNonNull(settings, "settings");
        this.repository = Objects.requireNonNull(repository, "repository");
        this.clock      = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Commits the working tree under the configured message template, when git is available and
     * auto-commit is enabled; does nothing otherwise.
     *
     * @param changeSummary what the change did, substituted into the template's
     *                      {@code {changeSummary}}
     * @throws GitAPIException if staging or committing fails
     */
    void recordIfEnabled(String changeSummary) throws GitAPIException {
        Optional<GitIntegration> git = repository.get();
        if (git.isEmpty()) {
            return;
        }
        if (!settings.isAutoCommitEnabled()) {
            return;
        }
        git.get().commitEverything(
                CommitMessage.render(settings.getCommitMessageTemplate(), changeSummary, clock));
    }
}
