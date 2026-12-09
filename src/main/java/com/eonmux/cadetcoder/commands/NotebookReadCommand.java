package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.context.FilePathResolver;
import com.eonmux.cadetcoder.logging.OperationOutcome;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import com.fasterxml.jackson.databind.JsonNode;
import picocli.CommandLine.*;

import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Callable;

/**
 * Shows a Jupyter notebook: its kernel, and every cell or the one cell asked for.
 *
 * <p>Keeps no state of its own between invocations beyond the picocli bindings, which only
 * {@link #call()} reads.</p>
 */
@Command (name = "notebookread", description = "Read Jupyter notebook contents")
public final class NotebookReadCommand extends LoggingCommandSupport
        implements CommandRegistry.Command, Callable<Integer> {

    private static final Set<String> CELL_FLAGS = Set.of("-c", "--cell");

    @Parameters (index = "0", description = "Path to the Jupyter notebook file")
    private String notebookPath;
    @Option (names = {"-c", "--cell"}, description = "Specific cell ID to read")
    private String cellId;

    /** Finds the notebook a path means, offering near matches when there is none. */
    private final FilePathResolver resolver;
    /** The files the session has seen, which a notebook shown here joins. */
    private final ReadBeforeEdit   reads;

    /**
     * @param treeWalk what a search for a notebook of a similar name skips
     * @param reads    the files the session has seen, which a notebook shown here joins
     */
    public NotebookReadCommand(ProjectTreeWalk treeWalk, ReadBeforeEdit reads) {
        this.resolver = new FilePathResolver(Objects.requireNonNull(treeWalk, "treeWalk"));
        this.reads    = Objects.requireNonNull(reads, "reads");
    }

    @Override
    public int execute(String[] args) {
        try {
            startCommandLogging("notebookread", args);
            logStep("Initializing notebook read command");

            // The command catalog advertises --cell=<id>; accept it as well as "--cell <id>".
            String[] expanded = CommandOptions.expandInlineValues(args, CELL_FLAGS);
            if (expanded.length == 0 || expanded[0] == null) {
                logErrorQuietly("execute", "No notebook path provided");
                OutputFormatter.printError("No notebook path provided");
                return finish(1);
            }

            String targetPath   = expanded[0];
            String targetCellId = cellIdIn(expanded);
            logStep("Notebook read configuration", String.format("Path: %s, Cell ID: %s",
                targetPath, targetCellId != null ? targetCellId : "all"));
            return finish(readNotebook(targetPath, targetCellId));
        } catch (IOException | InvalidPathException e) {
            logErrorQuietly("execute", "Notebook read execution failed", e);
            OutputFormatter.printError("Error reading notebook: " + e.getMessage());
            return finish(1);
        }
    }

    /** The cell id named after the path, the last one when several are, or {@code null}. */
    private static String cellIdIn(String[] args) {
        String named = null;
        int    at    = 1;
        while (at < args.length - 1) {
            if (args[at] != null && CELL_FLAGS.contains(args[at])) {
                named = args[at + 1];
                at += 2;
            } else {
                at++;
            }
        }
        return named;
    }

    private int finish(int exitCode) {
        completeCommandLogging(exitCode);
        return exitCode;
    }

    private int readNotebook(String targetPath, String targetCellId) throws IOException {
        logStep("Starting notebook read", String.format("Target: %s", targetPath));
        Path path = located(targetPath);
        if (path == null) {
            return 1;
        }
        if (!path.toString().endsWith(".ipynb")) {
            logWarning("File format warning", "File does not appear to be a Jupyter notebook (.ipynb)");
            OutputFormatter.printWarning("File does not appear to be a Jupyter notebook (.ipynb)");
        }
        JsonNode notebook = read(path);

        OutputFormatter.printHeader("Notebook: " + path.getFileName());
        printKernel(notebook.get("metadata"));

        JsonNode cells = notebook.get("cells");
        if (cells == null || !cells.isArray()) {
            logWarning("No cells found", "Notebook contains no cells");
            OutputFormatter.printWarning("No cells found in notebook");
            return 0;
        }
        logDataProcessing("parse", "notebook cells", cells.size(), 0);
        return targetCellId == null ? showAllCells(cells) : showOneCell(cells, targetCellId);
    }

    /** The notebook file a path names, or {@code null} having said why there is none. */
    private Path located(String targetPath) {
        logStep("Resolving file path", String.format("Path: %s", targetPath));
        Path path = NotebookFile.locate(targetPath, resolver);
        if (path == null) {
            logWarning("File not found", String.format("Notebook file not found: %s", targetPath));
        }
        return path;
    }

    private JsonNode read(Path path) throws IOException {
        logStep("Reading notebook file", String.format("File: %s", path.getFileName()));
        long     readStartTime = System.currentTimeMillis();
        JsonNode notebook      = NotebookFile.read(path);
        logFileOperation("read", path.toString(), OperationOutcome.SUCCEEDED);
        logPerformance("Notebook file read", System.currentTimeMillis() - readStartTime);
        // What is about to be shown is what earns the right to edit it later; see ReadBeforeEdit.
        reads.sawContents(path);
        return notebook;
    }

    private void printKernel(JsonNode metadata) {
        if (metadata == null || !metadata.has("kernelspec")) {
            return;
        }
        JsonNode kernelspec  = metadata.get("kernelspec");
        String   language    = kernelspec.has("language") ? kernelspec.get("language").asText() : "unknown";
        String   displayName =
                kernelspec.has("display_name") ? kernelspec.get("display_name").asText() : "unknown";
        logStep("Notebook metadata", String.format("Kernel: %s (%s)", displayName, language));
        OutputFormatter.printInfo("Kernel: " + displayName + " (" + language + ")");
    }

    private int showAllCells(JsonNode cells) {
        int position = 0;
        for (JsonNode cell : cells) {
            position++;
            NotebookCellPrinter.print(cell, NotebookCells.idOf(cell, position), position);
        }
        logDataProcessing("display", "cells", position, 0);
        OutputFormatter.printInfo("Total cells: " + position);
        return 0;
    }

    private int showOneCell(JsonNode cells, String targetCellId) {
        int position = 0;
        for (JsonNode cell : cells) {
            position++;
            String id = NotebookCells.idOf(cell, position);
            if (id.equals(targetCellId)) {
                NotebookCellPrinter.print(cell, id, position);
                logStep("Target cell found and displayed", String.format("Cell ID: %s", targetCellId));
                logStep("Specific cell read completed", String.format("Cell ID: %s", targetCellId));
                return 0;
            }
        }
        logErrorQuietly("readNotebook", String.format("Cell not found: %s", targetCellId));
        OutputFormatter.printError("Cell not found: " + targetCellId);
        return 1;
    }

    @Override
    public String getUsage() {
        return "notebookread <notebook_path> [-c|--cell <cell_id>]";
    }

    @Override
    public Integer call() {
        // Route the picocli path through execute() with reconstructed args so both entry points
        // share the command-logging lifecycle and argument validation (e.g. the missing-path
        // check), rather than diverging.
        List<String> argList = new ArrayList<>();
        if (notebookPath != null) {
            argList.add(notebookPath);
        }
        if (cellId != null) {
            argList.add("--cell");
            argList.add(cellId);
        }
        return execute(argList.toArray(new String[0]));
    }
}
