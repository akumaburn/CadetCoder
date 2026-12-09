package com.eonmux.cadetcoder;

import com.eonmux.cadetcoder.commands.CommandRegistry;
import com.eonmux.cadetcoder.commands.InputRouter;
import com.eonmux.cadetcoder.commands.InteractiveShell;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.session.SessionStore;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.UnifiedOutput;
import com.eonmux.cadetcoder.util.FailureReason;

import java.io.File;
import java.io.IOError;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runs what an invocation asked for, once {@link Main} has parsed it and built its services: the
 * interactive shell, a script, or one command line.
 *
 * <p>Not thread-safe: one instance serves one invocation, on the thread that parsed it.</p>
 */
final class InvocationRun {

    /**
     * Guards against re-entering script mode: a command that re-enters {@link Main} while a script
     * runs fails loudly instead of starting the script again, and again, until the stack overflows.
     */
    private static final AtomicBoolean SCRIPT_MODE_ACTIVE = new AtomicBoolean(false);

    private final Services       services;
    private final CommandFactory commands;

    /**
     * @param services the services of this invocation
     * @param commands builds the registries this invocation runs its commands in
     */
    InvocationRun(Services services, CommandFactory commands) {
        this.services = Objects.requireNonNull(services, "services");
        this.commands = Objects.requireNonNull(commands, "commands");
    }

    /**
     * One command line, routed by the same rules the shell prompt uses.
     *
     * @param commandArgs the words of the command line
     * @param config      the configuration, for the banner an empty line is answered with
     * @return the command's exit code
     */
    int commandLine(String[] commandArgs, Configuration config) {
        CommandRegistry    registry = commands.newRegistry();
        InputRouter.Routed routed   = InputRouter.route(commandArgs,
                registry.getCommands().keySet(), InputRouter.Mode.ARGV);
        if (routed.isEmpty()) {
            OnboardingBanner.print(config);
            return 0;
        }
        // An explicitly slash-prefixed command must fail loudly if it is not registered
        // rather than being forwarded to the model as a chat message.
        int exitCode = routed.isCommand()
                ? registry.executeRegistered(routed.getName(), routed.getArgs())
                : registry.executeCommand("chat", new String[] {routed.getText()});
        awaitWorkersBeforeExit();
        return exitCode;
    }

    /**
     * Lets a background worker run finish before the process ends.
     *
     * <p>Workers run on daemon threads inside this process, which is right for a session that stays
     * open — a shell, or an agentic run spanning many turns — and wrong for a one-shot invocation,
     * where {@code workers start} would otherwise launch several agents and kill them microseconds
     * later without reporting anything. Waiting here means the background form does something
     * sensible however it was reached, rather than being a trap in one of the ways it can be used.</p>
     */
    private void awaitWorkersBeforeExit() {
        services.background().workers().active().ifPresent(run -> {
            OutputFormatter.printInfo("Waiting for " + run.stillRunning().size()
                                      + " worker(s) to finish before exiting...");
            run.await(0);
        });
    }

    /**
     * Runs the interactive shell, where users enter commands directly.
     *
     * <p>The shell runs a terminal backend and a render loop. A failure to start them -- a defect,
     * a terminal that cannot be read, or a native library that will not load -- ends as one
     * reported failure with the console restored, not as a stack trace over a terminal still in raw
     * mode. There is no other shell to fall back to: building this one again would fail the same
     * way. A JVM that has run out of memory or stack is not caught. The session is saved however
     * the shell ends.</p>
     *
     * @return the shell's exit code: 0 on a clean exit, 1 when it failed or could not start
     */
    int startInteractiveMode() {
        InteractiveShell shell = null;
        try {
            shell = commands.newShell();
            return shell.runShell();
        } catch (RuntimeException | IOError | LinkageError e) {
            DebugLogger.getInstance().error("InvocationRun", "The interactive shell failed to start", e);
            OutputFormatter.printError("Failed to start the interactive shell: " + FailureReason.of(e));
            abandon(shell);
            return 1;
        } finally {
            services.session().get().saveSession();
        }
    }

    /**
     * Cleans up a shell that failed part-way through starting.
     *
     * <p>The warning goes to standard error through {@link UnifiedOutput}, not through the shell:
     * the shell that would have shown it is the thing that failed, and its console has been given
     * back by then.</p>
     */
    private static void abandon(InteractiveShell shell) {
        try {
            if (shell != null) {
                shell.requestQuit();
            }
        } catch (IllegalStateException cleanupEx) {
            UnifiedOutput.printlnErr("Warning: Console state may be corrupted. Try running 'reset' command.");
        }
    }

    /**
     * Executes commands from a script file; see {@link ScriptRun}.
     *
     * <p>Each command line is dispatched through {@link CommandRegistry}. It must NOT be re-run
     * through picocli on the same {@link Main}: its {@code --script} option would still be set, and
     * the run would re-enter script mode and recurse until a StackOverflowError.</p>
     *
     * @param path the script file as the command line named it
     * @return Exit code: 0 when every command succeeded, otherwise the worst (numerically largest)
     *         non-zero exit code observed, or 1 when the script itself could not be run
     */
    int script(String path) {
        File file = scriptToRun(path);
        if (file == null) {
            return 1;
        }
        if (!SCRIPT_MODE_ACTIVE.compareAndSet(false, true)) {
            OutputFormatter.printError("A script is already running; refusing to execute '" + path
                                       + "' recursively.");
            return 1;
        }
        try {
            return new ScriptRun(commands.newRegistry()).run(file);
        } finally {
            SCRIPT_MODE_ACTIVE.set(false);
            services.session().ifMade().ifPresent(SessionStore::saveSession);
        }
    }

    /** @return the script file, or {@code null} after saying why there is none to run */
    private static File scriptToRun(String path) {
        if (path == null || path.isEmpty()) {
            OutputFormatter.printError("Please provide a script file to execute.");
            return null;
        }
        File file = new File(path);
        if (!file.exists() || !file.isFile()) {
            OutputFormatter.printError("Script file not found: " + path);
            return null;
        }
        return file;
    }
}
