package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.jobs.BackgroundJob;
import com.eonmux.cadetcoder.jobs.JobRegistry;
import com.eonmux.cadetcoder.ui.InteractivePrompts;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.OutputRouter;

import java.util.List;
import java.util.Objects;

/**
 * Ends the interactive session at the person's request.
 *
 * <p>Holds no state, so one instance serves every thread.</p>
 */
@picocli.CommandLine.Command (name = "quit", description = "Exit")
public final class QuitCommand implements CommandRegistry.Command {

    /**
     * Sentinel exit code returned (instead of calling System.exit) when quit is invoked from a
     * non-interactive/agentic context. Callers that drive an interactive session should treat this
     * value as an "exit requested" signal and shut the session down on their own terms; agentic
     * dispatch can simply treat it as a successful no-op so a single 'quit' tool call cannot tear
     * down the host JVM.
     *
     * <p>The value is chosen to avoid colliding with the conventional 0 (success) / 1 (error) exit
     * codes used by the other commands.
     */
    public static final int EXIT_REQUESTED = 64;

    /** The session's jobs, which leaving stops. */
    private final JobRegistry jobs;

    /** @param jobs the session's jobs, which leaving stops and this says so first */
    public QuitCommand(JobRegistry jobs) {
        this.jobs = Objects.requireNonNull(jobs, "jobs");
    }

    /**
     * Says what leaving is about to stop.
     *
     * <p>A background job is a process, not a thread, so it survives the JVM unless something ends
     * it -- and {@code JobRegistry} installs a hook that does. Ending them is right: a session that
     * walked away from a watch build would leave it running with nothing left that knows about it,
     * and the next session would start another. Doing it silently is not: a server somebody started
     * on purpose is about to go away, and this is their one chance to say so, or to note what they
     * will have to start again by hand.</p>
     */
    private void reportJobsAboutToBeStopped() {
        List<BackgroundJob> running = jobs.running();
        if (running.isEmpty()) {
            return;
        }
        OutputFormatter.printWarning(
                "Stopping " + running.size()
                + (running.size() == 1 ? " background job:" : " background jobs:"));
        for (BackgroundJob job : running) {
            OutputFormatter.printInfo("  " + job.id() + "  " + job.command());
        }
    }

    @Override
    public int execute(String[] args) {
        if (ModelDispatch.isModelDriven()) {
            OutputFormatter.printInfo("The model asked to stop; ending this run rather than the session.");
            return EXIT_REQUESTED;
        }
        // Ending the session is the user's call. A non-interactive host means nobody typed quit, so
        // nothing is torn down and the caller decides what the sentinel means. A model is answered
        // above, because an agent loop runs inside the shell, where interactivity reads true. Asked
        // before the announcement, so a host that goes on running is never told it is exiting.
        if (!isInteractive()) {
            return EXIT_REQUESTED;
        }

        reportJobsAboutToBeStopped();
        OutputFormatter.printSuccess("Exiting CadetCoder.");

        OutputRouter router = OutputRouter.getInstance();
        if (router.isRouting()) {
            closeShell(router);
        } else {
            // Console mode: nothing to shut down first.
            System.exit(0);
        }
        return 0;
    }

    /**
     * Asks the running shell to close, so it restores its streams and saves the session before the
     * process ends, and exits directly when the shell cannot be reached.
     */
    private static void closeShell(OutputRouter router) {
        try {
            // Give the farewell a moment to display before the shell closes.
            Thread.sleep(100);
            if (!router.requestExit()) {
                router.stopRouting();
                System.exit(0);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            // Interrupted while waiting; still exit rather than return as if nothing were asked.
            router.stopRouting();
            System.exit(0);
        }
    }

    /**
     * Whether the interactive shell is running, and so whether quit has a UI to shut down in
     * order rather than a console to leave directly. Not the confirmation preference: a user who
     * turned prompts off is still at a terminal.
     */
    private boolean isInteractive() {
        return InteractivePrompts.someoneIsThere();
    }

    @Override
    public String getUsage() {
        return "quit";
    }
}
