package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.logging.OperationOutcome;
import com.eonmux.cadetcoder.logging.SecurityOutcome;
import com.eonmux.cadetcoder.security.Safeguards;
import com.eonmux.cadetcoder.session.SessionStore;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import picocli.CommandLine.*;

import com.eonmux.cadetcoder.context.FilePathResolver;
import com.eonmux.cadetcoder.security.WritePathPolicy;
import com.eonmux.cadetcoder.ui.OutputRouter;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Replaces, inserts or deletes one cell of a Jupyter notebook.
 *
 * <p>Keeps no state of its own between invocations beyond the picocli bindings, which only
 * {@link #call()} reads.</p>
 */
@Command (name = "notebookedit", description = "Edit Jupyter notebook cells")
public final class NotebookEditCommand extends LoggingCommandSupport
        implements CommandRegistry.Command, Callable<Integer> {

    /** Options that take a value, so {@code --flag=value} and {@code --flag value} both work. */
    private static final Set<String> VALUED = Set.of("-t", "--type", "-m", "--mode");

    @Parameters (index = "0", description = "Path to the Jupyter notebook file")
    private String notebookPath;
    @Parameters (index = "1", description = "Cell ID to edit")
    private String cellId;
    @Parameters (index = "2..*", description = "New source content for the cell")
    private String[] newSourceParts;
    @Option (names = {"-t", "--type"}, description = "Cell type (code or markdown)")
    private       String  cellType;
    @Option (names = {"-m", "--mode"}, description = "Edit mode (replace, insert, delete)")
    private String  editMode = "replace";
    @Option (names = {"-i", "--interactive"}, description = "Enter content interactively")
    private       boolean interactive;

    /** The run's safety policy: read-only mode and the write rules. */
    private final Safeguards             safeguards;
    /** Finds the notebook a path means, offering near matches when there is none. */
    private final FilePathResolver       resolver;
    /** The run's session, saved before the notebook is written so the edit can be undone. */
    private final Supplier<SessionStore> sessions;
    /** The files the session has seen, which a notebook edited must be among. */
    private final ReadBeforeEdit         reads;

    /**
     * @param safeguards the run's safety policy: read-only mode and the write rules
     * @param treeWalk   what a search for a notebook of a similar name skips
     * @param sessions   the run's session, saved before the notebook is written so the edit can be
     *                   undone
     * @param reads      the files the session has seen, which a notebook edited must be among and
     *                   a notebook written joins
     */
    public NotebookEditCommand(Safeguards safeguards, ProjectTreeWalk treeWalk,
                               Supplier<SessionStore> sessions, ReadBeforeEdit reads) {
        this.safeguards = Objects.requireNonNull(safeguards, "safeguards");
        this.resolver   = new FilePathResolver(Objects.requireNonNull(treeWalk, "treeWalk"));
        this.sessions   = Objects.requireNonNull(sessions, "sessions");
        this.reads      = Objects.requireNonNull(reads, "reads");
    }

    @Override
    public int execute(String[] args) {
        try {
            startCommandLogging("notebookedit", args);
            logStep("Initializing notebook edit command");

            // The command catalog advertises --type=<v>/--mode=<v>; accept those as well as the
            // space-separated form.
            String[] expanded = CommandOptions.expandInlineValues(args, VALUED);
            if (!NotebookEditRequest.namesNotebookAndCell(expanded)) {
                OutputFormatter.printError("A notebook path and a cell id are both required.");
                OutputFormatter.printInfo("Usage: " + CommandUsage.render(getUsage()));
                return finish(1);
            }
            NotebookEditRequest request = requestIn(expanded);
            return finish(request == null ? 1 : editNotebook(request));
        } catch (IOException | InvalidPathException e) {
            logErrorQuietly("execute", "Notebook edit execution failed", e);
            OutputFormatter.printError("Error editing notebook: " + e.getMessage());
            return finish(1);
        }
    }

    /** The request the arguments make, or {@code null} having said which flag lacks its value. */
    private NotebookEditRequest requestIn(String[] args) {
        NotebookEditRequest request;
        try {
            request = NotebookEditRequest.parse(args);
        } catch (IllegalArgumentException missingValue) {
            OutputFormatter.printError(missingValue.getMessage());
            return null;
        }
        logStep("Notebook edit configuration",
                String.format("Path: %s, Cell ID: %s, Mode: %s, Type: %s, Interactive: %b",
                              request.path(), request.cellId(), request.mode(), request.type(),
                              request.interactive()));
        return request;
    }

    private int finish(int exitCode) {
        completeCommandLogging(exitCode);
        return exitCode;
    }

    private int editNotebook(NotebookEditRequest request) throws IOException {
        logStep("Starting notebook edit", String.format("Target: %s", request.path()));
        if (safeguards.readOnly().isEnabled()) {
            logSecurityEvent("Read-only mode violation", "Attempted to edit notebook in read-only mode", SecurityOutcome.BLOCKED);
            safeguards.readOnly().refuse("edit notebook");
            return 1;
        }

        logStep("Resolving file path", String.format("Path: %s", request.path()));
        Path path = NotebookFile.locate(request.path(), resolver);
        if (path == null) {
            logWarning("File not found", String.format("Notebook file not found: %s", request.path()));
            return 1;
        }
        String refusal = refusalToWrite(path);
        if (refusal == null) {
            refusal = refusalOf(request);
        }
        if (refusal != null) {
            OutputFormatter.printError(refusal);
            return 1;
        }

        logStep("Saving session state for undo");
        sessions.get().saveState();
        return edit(path, request);
    }

    /**
     * Why this notebook file may not be written, or {@code null} when it may.
     *
     * <p>Applied to the resolved path, so an alternative the person chose is checked too.</p>
     */
    private String refusalToWrite(Path path) {
        // Without this an edit would overwrite an arbitrary resolved file with notebook JSON.
        if (!path.toString().endsWith(".ipynb")) {
            logWarning("File format error", "Refusing to edit non-notebook file (.ipynb required)");
            return "Cannot edit notebook: file is not a Jupyter notebook (.ipynb): " + path.getFileName();
        }
        // A notebook is a file like any other, and editing one obeys the same boundary as write
        // and edit rather than accepting whatever path it was handed.
        WritePathPolicy.Decision decision =
                new FileQuestion(safeguards).decideWrite("notebookedit", path);
        if (!decision.isAllowed()) {
            logSecurityEvent("NOTEBOOK_WRITE_VALIDATION", decision + ": " + path, SecurityOutcome.BLOCKED);
            return WritePathPolicy.reasonFor(decision, path);
        }
        // A cell is edited by naming it, and a model that has not read the notebook is naming a
        // cell it has not seen; see ReadBeforeEdit.
        return reads.reasonNotToChange(path, "notebookedit");
    }

    /** Why the request itself cannot be carried out, or {@code null} when it can. */
    private String refusalOf(NotebookEditRequest request) {
        // Checked on every mode that may persist a type, so an invalid one is never written.
        if (!request.hasValidType()) {
            logErrorQuietly("editNotebook", String.format("Invalid cell type: %s", request.type()));
            return "Invalid cell type: " + request.type() + " (expected one of code, markdown, raw)";
        }
        // A prompt would block forever inside the non-interactive agentic loop, which has no
        // console and no TUI input line.
        if (request.interactive() && !OutputRouter.getInstance().canPrompt()) {
            logWarning("Interactive unavailable", "Interactive mode requested without an interactive terminal");
            return "Interactive mode is not available in non-interactive sessions; provide the cell"
                   + " source as an argument instead";
        }
        return null;
    }

    /** Reads the notebook and makes the change the request's mode names. */
    private int edit(Path path, NotebookEditRequest request) throws IOException {
        Opened notebook = opened(path);
        if (notebook == null) {
            return 1;
        }
        logStep("Executing edit mode", String.format("Mode: %s", request.mode()));
        switch (request.mode().toLowerCase(Locale.ROOT)) {
            case "replace":
                return replaceCell(notebook, request);
            case "insert":
                return insertCell(notebook, request);
            case "delete":
                return deleteCell(notebook, request.cellId());
            default:
                logErrorQuietly("editNotebook", String.format("Unknown edit mode: %s", request.mode()));
                OutputFormatter.printError("Unknown edit mode: " + request.mode());
                return 1;
        }
    }

    /** The notebook read from disk, or {@code null} having said it holds no cells to edit. */
    private Opened opened(Path path) throws IOException {
        logStep("Reading notebook file", String.format("File: %s", path.getFileName()));
        long     readStartTime = System.currentTimeMillis();
        JsonNode root          = NotebookFile.read(path);
        logFileOperation("read", path.toString(), OperationOutcome.SUCCEEDED);
        logPerformance("Notebook file read", System.currentTimeMillis() - readStartTime);

        ArrayNode cells = NotebookCells.cellsOf(root);
        if (cells == null) {
            logErrorQuietly("editNotebook", "No cells found in notebook");
            OutputFormatter.printError("No cells found in notebook");
            return null;
        }
        logDataProcessing("parse", "notebook cells", cells.size(), 0);
        return new Opened(path, root, cells);
    }

    private int replaceCell(Opened notebook, NotebookEditRequest request) throws IOException {
        String targetId = request.cellId();
        logStep("Replacing cell", String.format("Cell ID: %s", targetId));
        ObjectNode cell = NotebookCells.cellNamed(notebook.cells(), targetId);
        if (cell == null) {
            return cellNotFound("replaceCell", targetId);
        }
        logStep("Cell found", String.format("Cell %s", targetId));

        int lines = NotebookCells.rewrite(cell, sourceFor(request), request.type());
        logDataProcessing("update", "cell source lines", lines, 0);

        save(notebook, "Writing updated notebook");
        OutputFormatter.printSuccess("Cell " + targetId + " updated successfully");
        return 0;
    }

    private int insertCell(Opened notebook, NotebookEditRequest request) throws IOException {
        String afterCellId = request.cellId();
        String type        = request.type();
        logStep("Inserting new cell", String.format("After cell ID: %s, Type: %s", afterCellId, type));
        if (type == null) {
            logErrorQuietly("insertCell", "Cell type is required for insert mode");
            OutputFormatter.printError("Cell type is required for insert mode");
            return 1;
        }

        String newCellId = UUID.randomUUID().toString();
        logStep("Creating new cell", String.format("New cell ID: %s", newCellId));
        ObjectNode newCell = NotebookCells.newCell(type, newCellId, sourceFor(request));
        logDataProcessing("create", "cell source lines", newCell.get("source").size(), 0);

        int at = NotebookCells.insertionIndex(notebook.cells(), afterCellId);
        if (at < 0) {
            return cellNotFound("insertCell", afterCellId);
        }
        logStep("Inserting cell", String.format("At index %d", at));
        notebook.cells().insert(at, newCell);

        save(notebook, "Writing updated notebook with new cell");
        OutputFormatter.printSuccess("New cell inserted successfully");
        return 0;
    }

    private int deleteCell(Opened notebook, String targetId) throws IOException {
        logStep("Deleting cell", String.format("Cell ID: %s", targetId));
        int index = NotebookCells.indexOf(notebook.cells(), targetId);
        if (index < 0) {
            return cellNotFound("deleteCell", targetId);
        }
        logStep("Cell found for deletion", String.format("Cell %s at index %d", targetId, index));
        notebook.cells().remove(index);

        save(notebook, "Writing updated notebook after deletion");
        logDataProcessing("delete", "remaining cells", notebook.cells().size(), 0);
        OutputFormatter.printSuccess("Cell " + targetId + " deleted successfully");
        return 0;
    }

    /**
     * Reports a cell id that names no cell.
     *
     * @param operation what was looking for it, for the log
     * @param id        the id as the caller wrote it
     */
    private int cellNotFound(String operation, String id) {
        logErrorQuietly(operation, String.format("Cell not found: %s", id));
        OutputFormatter.printError("Cell not found: " + id);
        return 1;
    }

    /** The new source: typed in when the request asks for that, otherwise its arguments. */
    private String sourceFor(NotebookEditRequest request) {
        if (!request.interactive()) {
            return request.source();
        }
        logStep("Getting interactive input");
        return InteractiveCellSource.read();
    }

    private void save(Opened notebook, String step) throws IOException {
        logStep(step);
        long writeStartTime = System.currentTimeMillis();
        NotebookFile.write(notebook.path(), notebook.root());
        // Having written it, the run knows what is in it; see ReadBeforeEdit.
        reads.sawContents(notebook.path());
        logFileOperation("write", notebook.path().toString(), OperationOutcome.SUCCEEDED);
        logPerformance("Notebook file write", System.currentTimeMillis() - writeStartTime);
    }

    /** A notebook read from disk and being changed: the file, its JSON, and that JSON's cells. */
    private record Opened(Path path, JsonNode root, ArrayNode cells) {
    }

    @Override
    public String getUsage() {
        // Options on their own lines, like grep/ls/glob/websearch. On one line this was 130
        // characters, which wraps on any normal terminal into an unreadable second row.
        return "notebookedit <notebook_path> <cell_id> [new_source] [options]\n" +
               "  -t, --type <code|markdown>          Cell type (required for insert)\n" +
               "  -m, --mode <replace|insert|delete>  What to do (default: replace)\n" +
               "  -i, --interactive                   Read the new source interactively";
    }

    @Override
    public Integer call() {
        // Route the picocli path through execute() with reconstructed args so both entry points
        // share the command-logging lifecycle and argument validation (e.g. the insufficient-args
        // check), rather than diverging.
        List<String> argList = new ArrayList<>();
        Stream.of(notebookPath, cellId).filter(Objects::nonNull).forEach(argList::add);
        if (newSourceParts != null) {
            Collections.addAll(argList, newSourceParts);
        }
        addOption(argList, "--type", cellType);
        // Only a non-default mode is forwarded, so the reconstructed args do not inflate the
        // positional count that execute()'s insufficient-args check relies on.
        if (!"replace".equalsIgnoreCase(editMode)) {
            addOption(argList, "--mode", editMode);
        }
        if (interactive) {
            argList.add("--interactive");
        }
        return execute(argList.toArray(new String[0]));
    }

    /** Adds an option and its value to an argument list, when it has a value. */
    private static void addOption(List<String> args, String flag, String value) {
        if (value != null) {
            args.add(flag);
            args.add(value);
        }
    }
}
