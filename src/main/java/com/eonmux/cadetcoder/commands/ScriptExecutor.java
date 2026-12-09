package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;

/**
 * Runs the commands of a script file, one per line; see {@link ScriptLine} for how a line is read.
 *
 * <p>Thread-safe: each run reads the file afresh and runs it in a command registry of its own.</p>
 */
public final class ScriptExecutor {
    private final String                 scriptFilePath;
    private final CommandRegistryFactory registries;

    /**
     * @param scriptFilePath the script to run
     * @param registries     makes the registry each run of the script dispatches through
     */
    public ScriptExecutor(String scriptFilePath, CommandRegistryFactory registries) {
        this.scriptFilePath = scriptFilePath;
        this.registries     = Objects.requireNonNull(registries, "registries");
    }

    /**
     * Executes every command in the script file.
     *
     * @return the worst (numerically largest) non-zero exit code observed across
     *         all executed commands, or 0 when every command succeeded. An unknown
     *         command counts as a failure (exit code 1).
     * @throws IOException if the script file cannot be read; a command that throws ends the
     *                     script, and its failure reaches the registry that dispatched it
     */
    public int executeScript() throws IOException {
        CommandRegistry registry = registries.newRegistry();
        try (BufferedReader br = Files.newBufferedReader(Path.of(scriptFilePath), StandardCharsets.UTF_8)) {
            return runAll(br, registry);
        } catch (IOException e) {
            OutputFormatter.printError("Failed to execute script: " + e.getMessage());
            throw e;
        }
    }

    /** Runs every command line the reader holds; returns the worst exit code seen. */
    private static int runAll(BufferedReader br, CommandRegistry registry) throws IOException {
        int    worstCode = 0;
        String line;
        while ((line = br.readLine()) != null) {
            Optional<ScriptLine> command = ScriptLine.parse(line);
            if (command.isPresent()) {
                worstCode = Math.max(worstCode, run(command.get(), registry));
            }
        }
        return worstCode;
    }

    /** Runs one command line; returns its exit code, 1 when the command is unknown. */
    private static int run(ScriptLine line, CommandRegistry registry) {
        CommandRegistry.Command command = registry.getCommand(line.commandName());
        if (command == null) {
            OutputFormatter.printError("Unknown command in script: " + line.commandName());
            return 1;
        }
        int result = command.execute(line.argumentArray());
        if (result != 0) {
            OutputFormatter.printWarning("Command '" + line.commandName() + "' failed with exit code " + result);
        }
        return result;
    }
}
