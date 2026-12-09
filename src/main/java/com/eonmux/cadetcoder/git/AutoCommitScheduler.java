package com.eonmux.cadetcoder.git;

import com.eonmux.cadetcoder.config.GitConfig;
import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.security.ReadOnlyGuard;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import org.eclipse.jgit.api.errors.GitAPIException;

import java.io.IOException;
import java.nio.file.*;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;

/**
 * Commits the working tree without being asked, on a timer or when a project file changes, as the
 * configuration says.
 *
 * <p>Thread-safe in the way it is used: {@link #start()} and {@link #stop()} are called from one
 * thread, commits run on the thread of the {@link DelayedWork} it is given, and the watch loop runs
 * on a thread of its own. What those threads share is the volatile running flag, the delayed work
 * and the watch service, each of which is safe to share.</p>
 */
public final class AutoCommitScheduler {

    /** Directories whose contents this tool writes itself, so a change in them means nothing. */
    private static final Set<String> NOT_THE_PROJECTS = Set.of(".git", ".cadet");

    /** How long a burst of changes has to stay quiet before the one commit it asks for is made. */
    private static final Duration QUIET_AFTER_CHANGES = Duration.ofSeconds(5);

    /** How long stopping waits for a commit that is already being made. */
    private static final Duration STOP_PATIENCE = Duration.ofSeconds(5);

    private final    GitIntegration gitIntegration;
    private          WatchService   watchService;
    private          Thread         watchThread;
    private volatile boolean        watchServiceRunning = false;

    /** The git settings: whether and when to commit, and under what message. */
    private final GitConfig     gitConfig;
    /** What {@code read-only} forbids, which includes a commit on a timer. */
    private final ReadOnlyGuard readOnly;
    /**
     * Where the commits run, on the interval or once changes have gone quiet, and the clock whose
     * moment a commit message's {@code {date}} and {@code {time}} name.
     */
    private final DelayedWork   later;
    /** Collapses a burst of changes into the one commit made after it. */
    private final Debouncer     debouncer;

    /**
     * @param gitIntegration the repository the commits are made in
     * @param gitConfig      the git settings: whether and when to commit, and under what message
     * @param readOnly       what {@code read-only} forbids, which includes a commit on a timer
     * @param later          where the commits run, on the interval or once changes have gone
     *                       quiet, and whose clock the commit messages name; {@link #stop()}
     *                       stops it
     */
    public AutoCommitScheduler(GitIntegration gitIntegration, GitConfig gitConfig,
                               ReadOnlyGuard readOnly, DelayedWork later) {
        this.gitIntegration = gitIntegration;
        this.gitConfig      = Objects.requireNonNull(gitConfig, "gitConfig");
        this.readOnly       = Objects.requireNonNull(readOnly, "readOnly");
        this.later          = Objects.requireNonNull(later, "later");
        this.debouncer      = new Debouncer(QUIET_AFTER_CHANGES, later);
    }

    /** Starts committing as the configuration's trigger says, or says why it will not. */
    public void start() {
        if (!gitConfig.isAutoCommitEnabled()) {
            return;
        }
        // Auto-commit writes to the repository on a timer, which a read-only run must not do.
        // Refused here rather than at each tick, so the reason is stated once instead of
        // becoming an error every hour.
        if (readOnly.isEnabled()) {
            OutputFormatter.printInfo("Auto-commit is off for this run: read-only mode is enabled.");
            return;
        }

        switch (triggerOf(gitConfig)) {
            case "oninterval":
                startOnInterval(gitConfig);
                break;
            case "onchange":
                startOnChange();
                break;
            default:
                OutputFormatter.printError(
                        "Unknown git.commitTrigger value: " + gitConfig.getCommitTrigger()
                        + ". Expected \"onChange\" or \"onInterval\".");
        }
    }

    /**
     * The configured trigger, lowercased.
     *
     * <p>It comes from the config file, so it can be absent as well as unrecognised; absent is
     * read as the empty string so that both are reported rather than thrown.</p>
     */
    private static String triggerOf(GitConfig gitConfig) {
        return gitConfig.getCommitTrigger() == null ? "" : gitConfig.getCommitTrigger().toLowerCase();
    }

    private void startOnInterval(GitConfig gitConfig) {
        int intervalMinutes = gitConfig.getAutoCommitIntervalMinutes();
        if (intervalMinutes < 1) {
            OutputFormatter.printError(
                    "git.autoCommitIntervalMinutes must be at least 1; auto-commit is off.");
            return;
        }
        later.every(Duration.ofMinutes(intervalMinutes),
                    () -> commitWhatChanged(gitConfig.getCommitMessageTemplate()));
        OutputFormatter.printSuccess("Auto-commit scheduler started with interval: " +
                                     intervalMinutes +
                                     " minutes.");
    }

    private void startOnChange() {
        try {
            startWatchService();
            OutputFormatter.printSuccess("Auto-commit scheduler started with 'onChange' trigger.");
        } catch (IOException e) {
            OutputFormatter.printError("Failed to start WatchService for 'onChange' trigger: " +
                                       e.getMessage());
        }
    }

    /**
     * Stages what the working tree has changed and commits it, if anything has.
     *
     * <h2>Why this stages rather than just committing</h2>
     *
     * <p>A commit records what is in the index, and nothing here puts anything there: the person
     * who would have chosen what to include is the whole reason this scheduler exists. Committing
     * without staging would write an empty commit every interval, or on every save, while the
     * edits it was supposed to be preserving stayed in the working tree -- a history full of
     * entries that record nothing, and no backup of the one thing it was for.</p>
     *
     * <h2>Why every failure is caught here</h2>
     *
     * <p>This is the body of a scheduled task. An exception that escaped it would cancel every
     * later run of the task without a word, so a failure is reported and the next tick tries
     * again.</p>
     *
     * @param template the configured message template
     */
    private void commitWhatChanged(String template) {
        try {
            gitIntegration.commitEverything(CommitMessage.render(template, null, later.clock()));
        } catch (RuntimeException | GitAPIException e) {
            DebugLogger.getInstance().error("AutoCommitScheduler", "Auto-commit failed", e);
            OutputFormatter.printError("Auto-commit failed: " + e.getMessage());
        }
    }

    private void startWatchService() throws IOException {
        watchService = FileSystems.getDefault().newWatchService();
        Path projectDir = Paths.get(System.getProperty("user.dir"));
        registerAll(projectDir);

        watchThread = new Thread(this::watchForChanges);
        watchThread.setDaemon(true); // Allow the application to exit even if this thread is running
        watchThread.start();
    }

    /** The watch thread's loop: waits for changes and commits after each burst of them. */
    private void watchForChanges() {
        watchServiceRunning = true;
        while (watchServiceRunning) {
            WatchKey key;
            try {
                key = watchService.take(); // Blocks until an event occurs
            } catch (InterruptedException e) {
                watchServiceRunning = false;
                Thread.currentThread().interrupt();
                return;
            }
            commitAfterProjectChanges(key);
            boolean valid = key.reset(); // Reset the key to receive further events
            if (!valid) {
                OutputFormatter.printWarning("WatchKey no longer valid, stopping WatchService.");
                watchServiceRunning = false;
            }
        }
    }

    /**
     * Schedules a commit for each change a key reports, each one replacing the one before.
     *
     * <p>Nothing is filtered by name here. What must not trigger a commit is everything under
     * {@code .git} and {@code .cadet}, and {@link #registerAll} never registers those, so no event
     * from them can arrive. A name test here could not do that job anyway: {@code event.context()}
     * is the file name relative to the watched directory, so it never contains ".git" for a file
     * inside {@code .git} -- while {@code .gitignore} and {@code .gitattributes}, which are the
     * project's files, would match it.</p>
     *
     * @param key the watched directory's key, holding the events the watch reported for it
     */
    void commitAfterProjectChanges(WatchKey key) {
        for (WatchEvent<?> event : key.pollEvents()) {
            if (isProjectChange(event.kind())) {
                debouncer.debounce(() -> commitWhatChanged(gitConfig.getCommitMessageTemplate()));
            }
        }
    }

    /** Whether an event is a file being modified, created or deleted, rather than an overflow. */
    private static boolean isProjectChange(WatchEvent.Kind<?> kind) {
        return kind == StandardWatchEventKinds.ENTRY_MODIFY
               || kind == StandardWatchEventKinds.ENTRY_CREATE
               || kind == StandardWatchEventKinds.ENTRY_DELETE;
    }

    /**
     * Watches the project tree for changes.
     *
     * <p>{@code .git} and {@code .cadet} are skipped whole. Not registering the directory itself
     * would not be enough: the walk would carry on into it and register every one of its
     * subdirectories, whose names are not {@code .git}. A commit writes objects and refs under
     * {@code .git}, those writes would arrive as changes, and the change would trigger the next
     * commit -- the scheduler feeding itself.</p>
     *
     * @param start the project directory
     * @throws IOException if the tree cannot be walked or a directory cannot be registered
     */
    private void registerAll(final Path start) throws IOException {
        Files.walkFileTree(start, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, java.nio.file.attribute.BasicFileAttributes attrs)
                    throws IOException {
                if (!isTheProjects(dir)) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                dir.register(watchService,
                        StandardWatchEventKinds.ENTRY_CREATE,
                        StandardWatchEventKinds.ENTRY_DELETE,
                        StandardWatchEventKinds.ENTRY_MODIFY);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    /**
     * Whether a directory holds the project's own work rather than bookkeeping kept beside it.
     *
     * @param directory the directory being visited
     * @return false for {@code .git} and {@code .cadet}, whose contents change as a result of what
     *         this scheduler does
     */
    static boolean isTheProjects(Path directory) {
        Path name = directory.getFileName();
        return name == null || !NOT_THE_PROJECTS.contains(name.toString());
    }

    /** Stops the timer, any pending commit and the watch, waiting a few seconds for each. */
    public void stop() {
        stopScheduler();
        if (watchServiceRunning) {
            stopWatching();
        }
    }

    private void stopScheduler() {
        try {
            later.stop(STOP_PATIENCE);
            OutputFormatter.printSuccess("Auto-commit scheduler stopped.");
        } catch (InterruptedException e) {
            OutputFormatter.printError("Auto-commit scheduler interrupted during shutdown.");
        }
    }

    private void stopWatching() {
        watchServiceRunning = false;
        if (watchThread != null) {
            watchThread.interrupt();
            try {
                watchThread.join(5000); // Wait for the thread to finish
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (watchService != null) {
            try {
                watchService.close();
            } catch (IOException e) {
                OutputFormatter.printError("Error closing WatchService: " + e.getMessage());
            }
        }
        OutputFormatter.printSuccess("WatchService stopped.");
    }

    /** Runs only the last of a burst of actions, once the burst has been quiet for a delay. */
    private static final class Debouncer {
        private final    Duration            quiet;
        private final    DelayedWork         later;
        private volatile DelayedWork.Pending last;

        /**
         * @param quiet how long the burst has to stay quiet before its last action runs
         * @param later where the action runs
         */
        Debouncer(Duration quiet, DelayedWork later) {
            this.quiet = quiet;
            this.later = later;
        }

        /** Runs {@code action} once the burst goes quiet, in place of the one asked for before it. */
        void debounce(Runnable action) {
            DelayedWork.Pending previous = last;
            if (previous != null) {
                previous.cancel();
            }
            last = later.after(quiet, action);
        }
    }
}
