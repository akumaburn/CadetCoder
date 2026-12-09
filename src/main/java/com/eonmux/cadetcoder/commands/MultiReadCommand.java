package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.security.SecurityValidator;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import picocli.CommandLine.Command;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Reads several files in one call.
 *
 * <h2>Why</h2>
 *
 * <p>Gathering context is the bulk of what the agentic loop does, and it could only ever read one
 * file per turn. Understanding five files cost five model round trips, five tool dispatches and five
 * chances for the loop to be derailed - and each turn carried the whole transcript, so the cost grew
 * with every file. One call that returns all five is dramatically cheaper and gives the model the
 * whole picture before it has to decide anything.</p>
 *
 * <h2>How</h2>
 *
 * <p>Every file is read by delegating to {@link ReadCommand}, deliberately: path resolution,
 * project-boundary enforcement, the sensitive-credential-file refusal and binary detection all live
 * there, and a batch reader that reimplemented any of it would be a way to read what {@code read}
 * refuses. Each file therefore gets exactly the same treatment it would get on its own, and the
 * familiar {@code File: ...} header keeps every line attributable to its file.</p>
 *
 * <h2>Budgets</h2>
 *
 * <p>Reading many files can trivially exceed the model's context, so three limits apply, and every
 * one of them reports what it dropped rather than silently truncating:</p>
 *
 * <ul>
 *   <li>{@code --max-files} - how many files may be read at all (default {@value #DEFAULT_MAX_FILES}).</li>
 *   <li>{@code --limit} - lines per file, the same meaning and default as {@code read}.</li>
 *   <li>{@code --max-total-lines} - lines across the whole batch (default
 *       {@value #DEFAULT_MAX_TOTAL_LINES}), which is the one that actually protects the context
 *       window.</li>
 * </ul>
 *
 * <p>A file that cannot be read does not abort the batch: the failure is reported in place and the
 * remaining files are still read, because "three of these five exist" is a useful answer.</p>
 */
@Command (name = "multiread", description = "Read several files in one call")
public final class MultiReadCommand extends LoggingCommandSupport
        implements CommandRegistry.Command, CommandRegistry.InterruptibleCommand {

    /** Default number of files a single call may read. */
    static final int DEFAULT_MAX_FILES = 50;

    /** Default lines per file; matches {@code read}'s own default. */
    static final int DEFAULT_LIMIT = ReadRange.DEFAULT_LIMIT;

    /** Default number of lines the whole batch may emit. */
    static final int DEFAULT_MAX_TOTAL_LINES = 20000;

    private CommandRegistry.InterruptionContext interruptionContext;

    /** Reads each file of a batch, as {@code read} would on its own. */
    private final ReadCommand reader;

    /**
     * @param rules    the run's file rules, which decide whether each file may be read
     * @param treeWalk what a search for a file of a similar name skips
     * @param reads    the files the session has seen, which each file read joins
     */
    public MultiReadCommand(SecurityValidator rules, ProjectTreeWalk treeWalk,
                            ReadBeforeEdit reads) {
        this.reader = new ReadCommand(rules, treeWalk, reads);
    }

    @Override
    public void setInterruptionContext(CommandRegistry.InterruptionContext context) {
        this.interruptionContext = context;
    }

    @Override
    public boolean shouldInterrupt() {
        return CommandRegistry.InterruptibleCommand.stopWasAsked(interruptionContext);
    }

    @Override
    public int execute(String[] args) {
        startCommandLogging("multiread", args);
        int exitCode = readNamedFiles(args);
        completeCommandLogging(exitCode);
        return exitCode;
    }

    private int readNamedFiles(String[] args) {
        // Accept --flag=value as well as --flag value, matching what the catalog promises.
        String[] normalized = CommandOptions.expandInlineValues(args, MultiReadOptions.VALUE_OPTIONS);

        Optional<MultiReadOptions> parsed = MultiReadOptions.parse(normalized,
                                                                   CommandUsage.render(getUsage()));
        if (parsed.isEmpty()) {
            return 1;
        }
        MultiReadOptions options = parsed.get();
        if (options.paths().isEmpty()) {
            OutputFormatter.printError("No file paths provided");
            OutputFormatter.printInfo("Usage:");
            OutputFormatter.printInfo("  " + CommandUsage.render(getUsage()));
            return 1;
        }

        GlobExpansion expansion = GlobExpansion.of(options.paths());
        if (expansion.resolved().isEmpty()) {
            OutputFormatter.printError("No files matched: " + String.join(" ", options.paths()));
            return 1;
        }
        return new MultiReadBatch(options, expansion, this::shouldInterrupt, reader).read();
    }

    /**
     * The paths an argument vector names, as {@link MultiReadOptions#parse} collects them.
     *
     * <p>For the check that runs before the command, which asks the person about each path the
     * file rules refuse. Glob patterns are returned as written.</p>
     *
     * @param args the argument vector
     * @return the path arguments, in order
     */
    static List<String> pathArguments(String[] args) {
        List<String> paths = new ArrayList<>();
        for (int i = 0; args != null && i < args.length; i++) {
            String token = args[i];
            if (token == null) {
                continue;
            }
            if (MultiReadOptions.VALUE_OPTIONS.contains(token)) {
                i++;
            } else if (!(token.startsWith("-") && token.length() > 1) && !token.trim().isEmpty()) {
                paths.add(token.trim());
            }
        }
        return paths;
    }

    /**
     * The files an argument vector reads, with each glob expanded as the command expands it.
     *
     * <p>For the check that runs before the command. The person is asked about the files that
     * will be read, so a yes grants those files. A yes to a pattern would grant a name no file
     * has. A glob that matches nothing names no file, and the command reports it.</p>
     *
     * @param args the argument vector
     * @return the files, in the order the command reads them
     */
    static List<String> filesNamed(String[] args) {
        return GlobExpansion.of(pathArguments(args)).resolved();
    }

    @Override
    public String getUsage() {
        return "multiread <path...> [options]\n"
             + "  Paths may be literal files or globs (*.java, src/**/*.md).\n"
             + "  -l, --limit <n>            Max lines per file (default " + DEFAULT_LIMIT + ")\n"
             + "  -o, --offset <n>           First line to read in each file (default 1)\n"
             + "      --max-files <n>        Max files to read (default " + DEFAULT_MAX_FILES + ")\n"
             + "      --max-total-lines <n>  Max lines for the whole batch (default "
             + DEFAULT_MAX_TOTAL_LINES + ")\n"
             + "  Options accept --flag=value or --flag value.\n"
             + "  A file that cannot be read is reported in place; the rest are still read.\n"
             + "  Exit 0 if at least one file was read, 1 if none were.";
    }
}
