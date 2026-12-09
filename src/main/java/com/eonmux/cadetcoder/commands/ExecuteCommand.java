package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.context.FilePathResolver;
import com.eonmux.cadetcoder.error.FailureReporter;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.ExitCode;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Objects;

/** Runs a script file of this tool's commands, one per line, through {@link ScriptExecutor}. */
@Command (name = "execute", description = "Run a file of commands, one per line")
public final class ExecuteCommand implements CommandRegistry.Command, java.util.concurrent.Callable<Integer> {

    @Parameters (index = "0", description = "Path to script file")
    private String scriptFilePath;

    private final CommandRegistryFactory registries;
    /** Finds the script a path means, offering near matches when there is none. */
    private final FilePathResolver       resolver;
    /** The reporter of a script that could not be read. */
    private final FailureReporter        failures;

    /**
     * @param registries makes the registry a script runs in, its commands apart from the caller's
     * @param treeWalk   what a search for a script of a similar name skips
     * @param failures   the reporter of a script that could not be read
     */
    public ExecuteCommand(CommandRegistryFactory registries, ProjectTreeWalk treeWalk,
                          FailureReporter failures) {
        this.registries = Objects.requireNonNull(registries, "registries");
        this.resolver   = new FilePathResolver(Objects.requireNonNull(treeWalk, "treeWalk"));
        this.failures   = Objects.requireNonNull(failures, "failures");
    }

    @Override
    public Integer call() throws Exception {
        return execute(new String[] {scriptFilePath});
    }

    @Override
    public int execute(String[] args) {
        if (args.length == 0) {
            OutputFormatter.printError("Script file path is required");
            return 1;
        }

        // A local, not the field. The registry builds one ExecuteCommand and hands it every
        // run, so a field written here is the argument the NEXT run starts from; the field is
        // picocli's binding for call() and nothing else.
        ScriptChoice choice = scriptAt(args[0]);
        if (choice.script() == null) {
            return choice.exitCode();
        }
        try {
            return runScript(choice.script());
        } catch (IOException e) {
            failures.handleException(e);
            return 1;
        }
    }

    /**
     * Which script a run is for, or how it ends without one.
     *
     * @param script   the script to run, or {@code null} when there is none
     * @param exitCode what the run ends with when there is no script
     */
    private record ScriptChoice(Path script, int exitCode) {
    }

    /**
     * Finds the script a path names, offering the person near matches when it names none.
     *
     * @param requestedPath the path as given
     * @return the script, or the exit code to end with (an error has been printed)
     */
    private ScriptChoice scriptAt(String requestedPath) {
        Path                          currentDir = Paths.get(System.getProperty("user.dir"));
        FilePathResolver.ResolvedPath resolved   = resolver.resolve(requestedPath, currentDir);
        if (resolved.exists()) {
            return new ScriptChoice(resolved.getPath(), 0);
        }
        OutputFormatter.printError(resolved.getErrorMessage());
        if (!resolved.hasAlternatives()) {
            return new ScriptChoice(null, 1);
        }
        Path selected = resolved.selectFromAlternatives();
        if (selected == null) {
            // Nobody chose one of the alternatives, so nothing was run. That is the user
            // declining rather than the command failing.
            OutputFormatter.printWarning("Invalid selection. Operation cancelled.");
            return new ScriptChoice(null, ExitCode.INTERRUPTED);
        }
        return new ScriptChoice(selected, 0);
    }

    /** Runs the script and says how it went. */
    private int runScript(Path script) throws IOException {
        ScriptExecutor executor       = new ScriptExecutor(script.toString(), registries);
        int            scriptExitCode = executor.executeScript();
        if (scriptExitCode == 0) {
            OutputFormatter.printSuccess("Script executed successfully.");
        } else {
            OutputFormatter.printError("Script completed with failures (exit code " + scriptExitCode + ")");
        }
        return scriptExitCode;
    }


    @Override
    public String getUsage() {
        return "execute <script_file>";
    }
}
