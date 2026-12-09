package com.eonmux.cadetcoder;

import com.eonmux.cadetcoder.commands.CommandRegistry;
import com.eonmux.cadetcoder.commands.ScriptLine;

import com.eonmux.cadetcoder.ui.OutputFormatter;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Runs a script given with {@code --script}: each command line is dispatched through
 * {@link CommandRegistry}, exactly the way the interactive shell runs a typed line; see
 * {@link ScriptLine} for how a line is read.
 *
 * <p>Not thread-safe: run one script at a time, because the commands of its registry keep the
 * state of the run they are in.</p>
 */
final class ScriptRun {

    private final CommandRegistry registry;

    /** @param registry the registry every line of the script is dispatched through */
    ScriptRun(CommandRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    /**
     * Runs every command in the file.
     *
     * @param file the script, which exists
     * @return 0 when every command succeeded, otherwise the worst (numerically largest) non-zero
     *         exit code observed, or 1 when the file could not be read
     */
    int run(File file) {
        try {
            List<String> lines     = Files.readAllLines(file.toPath());
            int          worstCode = 0;
            for (String line : lines) {
                Optional<ScriptLine> command = ScriptLine.parse(line);
                if (command.isPresent()) {
                    worstCode = Math.max(worstCode, run(command.get()));
                }
            }
            OutputFormatter.printSuccess("Script execution completed.");
            return worstCode;
        } catch (IOException e) {
            OutputFormatter.printError("Failed to execute script: " + e.getMessage());
            return 1;
        }
    }

    private int run(ScriptLine line) {
        OutputFormatter.printInfo("Executing command: " + line.text());
        int exitCode = registry.executeCommand(line.commandName(), line.argumentArray());
        if (exitCode != 0) {
            OutputFormatter.printWarning("Command '" + line.commandName() + "' failed with exit code "
                                         + exitCode);
        }
        return exitCode;
    }
}
