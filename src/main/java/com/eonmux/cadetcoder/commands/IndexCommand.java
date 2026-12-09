package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.context.ContextEngine;
import com.eonmux.cadetcoder.context.ContextEngineSource;
import com.eonmux.cadetcoder.error.FailureReporter;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import picocli.CommandLine.Command;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.Objects;

@Command (name = "index", description = "Rebuild the searchable index of the project's files")
public final class IndexCommand implements CommandRegistry.Command {

    /** The reporter of an index that could not be opened, read or written. */
    private final FailureReporter     failures;
    /** The project's search index, opened by the first reindex. */
    private final ContextEngineSource index;

    /**
     * @param failures the reporter of an index that could not be opened, read or written
     * @param index    the project's search index, opened by the first reindex
     */
    public IndexCommand(FailureReporter failures, ContextEngineSource index) {
        this.failures = Objects.requireNonNull(failures, "failures");
        this.index    = Objects.requireNonNull(index, "index");
    }

    @Override
    public int execute(String[] args) {
        // index-search-2: the catalog advertises "index [path]". Honor a single optional path
        // argument (validated below) and reject any extra arguments with a clear message instead
        // of silently ignoring them.
        String[] cleanArgs = stripBlanks(args);
        if (cleanArgs.length > 1) {
            OutputFormatter.printError(
                    "Too many arguments. Usage: " + CommandUsage.render(getUsage()));
            return 1;
        }
        if (cleanArgs.length == 1 && !announceScope(cleanArgs[0])) {
            return 1;
        }
        try {
            reindex();
            return 0;
        } catch (IOException | UncheckedIOException | IllegalStateException e) {
            // The index could not be opened, read or written, or Lucene found it closed under it.
            failures.handleException(e);
            return 1;
        }
    }

    /**
     * Says what a path argument changes, which is nothing about the scope of the reindex.
     *
     * @param pathArg the path the caller named
     * @return whether the path exists, so the reindex may go ahead
     */
    private static boolean announceScope(String pathArg) {
        if (!new File(pathArg).exists()) {
            OutputFormatter.printError("Path does not exist: " + pathArg);
            return false;
        }
        // The index engine reindexes the whole project (incrementally), so a subtree path cannot
        // be scoped independently. Be explicit about that rather than implying a partial reindex
        // occurred.
        OutputFormatter.printInfo(
                "Reindexing the full project (subtree scoping is not supported); "
                        + "changes under " + pathArg + " will be picked up.");
        return true;
    }

    /** Brings the index up to date with the project and reports what changed. */
    private void reindex() throws IOException {
        ContextEngine contextEngine = index.open();
        if (contextEngine.wasIndexRebuilt()) {
            OutputFormatter.printWarning(
                    "The existing index could not be read (it was written by a different "
                            + "version) and has been rebuilt from scratch.");
        }
        // One line for one action, not one from the engine for the reindex its own constructor
        // runs, another for the one this command asks for, and a third from this command saying
        // the same thing in different words.
        ContextEngine.ReindexSummary summary = contextEngine.reindex();
        OutputFormatter.printSuccess("Code index updated. " + summary.describe());
    }

    /**
     * Removes null and blank entries from the raw argument array so accidental whitespace tokens
     * are not treated as a path argument.
     *
     * @param args the raw arguments (may be {@code null})
     * @return a new array containing only non-blank arguments
     */
    private static String[] stripBlanks(String[] args) {
        if (args == null) {
            return new String[0];
        }
        return Arrays.stream(args)
                .filter(a -> a != null && !a.trim().isEmpty())
                .toArray(String[]::new);
    }

    @Override
    public String getUsage() {
        return "index [path]";
    }
}
