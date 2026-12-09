package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.error.FailureReporter;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import picocli.CommandLine;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.regex.PatternSyntaxException;

@CommandLine.Command (
        name = "glob",
        description = "Find files matching glob patterns"
)
public final class GlobCommand extends LoggingCommandSupport implements CommandRegistry.Command, java.util.concurrent.Callable<Integer> {

    /** Which directories below the start the walk skips. */
    private final ProjectTreeWalk treeWalk;
    /** The reporter of a glob that could not be run. */
    private final FailureReporter failures;
    /** The time each match's age is counted to, and the zone a date is written in. */
    private final Clock           clock;

    /**
     * @param treeWalk which directories below the start the walk skips
     * @param failures the reporter of a glob that could not be run
     * @param clock    the time each match's age is counted to, and the zone a date is written in
     */
    public GlobCommand(ProjectTreeWalk treeWalk, FailureReporter failures, Clock clock) {
        this.treeWalk = Objects.requireNonNull(treeWalk, "treeWalk");
        this.failures = Objects.requireNonNull(failures, "failures");
        this.clock    = Objects.requireNonNull(clock, "clock");
    }

    @CommandLine.Parameters (index = "0", description = "Glob pattern to match files (e.g., **/*.java, src/**/*.ts)")
    private String pattern;

    @CommandLine.Option (names = {"-p", "--path"},
                         description = "Base path to search from (default: current directory)")
    private String basePath = ".";

    @CommandLine.Option (names = {"-l", "--limit"}, description = "Maximum number of results to return")
    private Integer limit;

    @CommandLine.Option (names = {"-s", "--sort"}, description = "Sort by: name, time, size (default: time)")
    private String sortBy = "time";

    @CommandLine.Option (names = {"-r", "--reverse"}, description = "Reverse sort order")
    private boolean reverseSort;

    @CommandLine.Option (names = {"-d", "--include-dirs"}, description = "Include directories in results")
    private boolean includeDirs;

    @CommandLine.Option (names = {"-f", "--full-path"}, description = "Show full absolute paths")
    private boolean showFullPath;

    @CommandLine.Option (names = {"--max-depth"},
                         description = "Maximum directory depth to search, matching Files.walkFileTree semantics: "
                                       + "0 = the start directory only (no files below it are visited), "
                                       + "1 = the start directory and its immediate children, and so on. "
                                       + "Must not be negative.")
    private int maxDepth = Integer.MAX_VALUE;

    @CommandLine.Option (names = {"-h", "--help"}, usageHelp = true, description = "Show this help message")
    private boolean helpRequested;


    @Override
    public Integer call() {
        return execute(null);
    }

    /**
     * Runs one glob, on an instance that has never run one before.
     *
     * <p>The registry builds a single {{@code GlobCommand}} and hands it every {{@code glob}} for the
     * life of the session, so every field of this class is otherwise shared between runs. That used
     * to be answered by putting each field back by hand before parsing -- a second statement of the
     * defaults the declarations already make, and one that goes out of date the moment a field is
     * added without anybody remembering it.</p>
     *
     * <p>A {{@code null}} argument vector is {{@link #call()}}'s dispatch, which has already parsed
     * into this instance: that instance is the invocation's, and there is nothing to hand over.</p>
     *
     * @param args the argument vector, or {{@code null}} when picocli has already bound the fields
     * @return the exit code
     */
    @Override
    public int execute(String[] args) {
        if (args == null) {
            return executeOnce(null);
        }
        return new GlobCommand(treeWalk, failures, clock).executeOnce(args);
    }

    private int executeOnce(String[] args) {
        try {
            startCommandLogging("glob", args);
            logStep("Initializing glob command");

            // A null argv means picocli's Callable dispatch (call()) has already bound the fields;
            // re-parsing null would throw, so this run uses them as they are.
            OptionalInt parsed = args == null ? OptionalInt.empty() : parsed(args);
            if (parsed.isPresent()) {
                return parsed.getAsInt();
            }
            OptionalInt refused = refusal();
            if (refused.isPresent()) {
                return refused.getAsInt();
            }
            return searched();
        } catch (PatternSyntaxException e) {
            return failed("Invalid glob pattern", "Invalid glob pattern: ", e);
        } catch (IOException e) {
            logError("execute", "File system operation failed", e);
            failures.handleException(e);
            return finished(1);
        } catch (IllegalArgumentException e) {
            // A base path the file system cannot represent.
            return failed("Glob command execution failed", "Glob command failed: ", e);
        }
    }

    /**
     * Reports a failure through the standard error channel, with its cause kept.
     *
     * @param logged    what the command log says went wrong
     * @param shownLead what the error shown to the person starts with, before the cause's message
     * @param cause     the failure
     * @return the exit code
     */
    private int failed(String logged, String shownLead, IllegalArgumentException cause) {
        logError("execute", logged, cause);
        failures.handleException(new Exception(shownLead + cause.getMessage(), cause));
        return finished(1);
    }

    /**
     * Reads the argument vector into this instance.
     *
     * @param args the argument vector
     * @return the exit code when the run ends here -- help was asked for, or the arguments do not
     *         parse -- and nothing when it goes on
     */
    private OptionalInt parsed(String[] args) {
        try {
            new CommandLine(this).parseArgs(args);
        } catch (CommandLine.ParameterException e) {
            // The user-facing line is picocli's own sentence, followed by the usage text; logging
            // it quietly keeps the operation name and exception class in the log where they help,
            // instead of on screen where they do not.
            logErrorQuietly("execute", "Command line parsing failed", e);
            OutputFormatter.printError(e.getMessage());
            OutputFormatter.printInfo("Usage: " + CommandUsage.render(getUsage()));
            return OptionalInt.of(finished(1));
        }
        if (!helpRequested) {
            return OptionalInt.empty();
        }
        logStep("Help requested, displaying usage");
        OutputFormatter.println(CommandUsage.render(getUsage()));
        return OptionalInt.of(finished(0));
    }

    /** Closes this run's log with an exit code, and returns it. */
    private int finished(int exitCode) {
        completeCommandLogging(exitCode);
        return exitCode;
    }

    /**
     * Says why the run cannot go ahead, whichever entry point it came by.
     *
     * @return the exit code when the pattern is missing or the depth is negative, and nothing when
     *         the run can go on
     */
    private OptionalInt refusal() {
        if (pattern == null || pattern.trim().isEmpty()) {
            logErrorQuietly("execute", "Missing required parameter: pattern");
            OutputFormatter.printError("Missing required parameter: pattern");
            OutputFormatter.printInfo("Usage: " + CommandUsage.render(getUsage()));
            return OptionalInt.of(finished(1));
        }
        // Files.walkFileTree treats 0 as "start directory only" and rejects negatives with an
        // IllegalArgumentException; this says so plainly before the walk would.
        if (maxDepth < 0) {
            logErrorQuietly("execute", String.format("Invalid --max-depth: %d", maxDepth));
            OutputFormatter.printError("Invalid --max-depth: " + maxDepth
                    + " (must be 0 or greater; 0 searches only the start directory)");
            return OptionalInt.of(finished(1));
        }
        return OptionalInt.empty();
    }

    /**
     * Walks the base path for the pattern and lists what it found.
     *
     * @return the exit code
     * @throws IOException if the walk cannot start
     */
    private int searched() throws IOException {
        logStep("Glob configuration", String.format("Pattern: %s, Base path: %s, Sort: %s, Limit: %s",
            pattern, basePath, sortBy, limit != null ? limit.toString() : "none"));
        Path startPath = Paths.get(basePath).toAbsolutePath().normalize();
        logStep("Starting path validation", String.format("Path: %s", startPath));
        if (!Files.exists(startPath)) {
            logError("execute", String.format("Path does not exist: %s", basePath));
            failures.handleException(new Exception("Path does not exist: " + basePath));
            return finished(1);
        }

        List<GlobMatch> matches = walked(startPath);
        if (matches.isEmpty()) {
            logWarning("No matches found", String.format("No files found matching pattern: %s", pattern));
            OutputFormatter.printWarning("No files found matching pattern: " + pattern);
        } else {
            show(matches, startPath);
        }
        return finished(0);
    }

    /** Walks the tree below the start path, collecting what the pattern matches, and times it. */
    private List<GlobMatch> walked(Path startPath) throws IOException {
        logStep("Beginning file search", String.format("Pattern: %s, Max depth: %d", pattern, maxDepth));
        long searchStartTime = System.currentTimeMillis();
        logStep("Creating file matcher", String.format("Pattern: %s", pattern));
        GlobWalk.Query query = new GlobWalk.Query(
                startPath, FileSystems.getDefault().getPathMatcher("glob:" + pattern), includeDirs);
        List<GlobMatch> matches        = GlobWalk.run(query, maxDepth, this, treeWalk);
        long            searchDuration = System.currentTimeMillis() - searchStartTime;
        logPerformance("File pattern matching", searchDuration);
        logDataProcessing("search", "files found", matches.size(), searchDuration);
        return matches;
    }

    /** Sorts the matches, cuts them to {@code --limit}, and lists them. */
    private void show(List<GlobMatch> matches, Path startPath) {
        logStep("Sorting and displaying results", String.format("Found %d matches", matches.size()));
        long            sortStartTime = System.currentTimeMillis();
        List<GlobMatch> shown         = sortedWithinLimit(matches);
        logPerformance("File sorting", System.currentTimeMillis() - sortStartTime);
        new GlobListing(startPath, showFullPath, clock).show(shown, matches.size() - shown.size(), pattern, this);
    }

    /**
     * The matches in the order asked for, cut to {@code --limit}.
     *
     * @param matches every match the walk found
     * @return a new list of the ones to show
     */
    private List<GlobMatch> sortedWithinLimit(List<GlobMatch> matches) {
        logStep("Setting up sort comparator", String.format("Sort by: %s, Reverse: %b", sortBy, reverseSort));
        List<GlobMatch> sorted = new ArrayList<>(matches);
        sorted.sort(new GlobOrder(sortBy, reverseSort).comparator());
        logStep("Matches sorted successfully", String.format("Sorted %d items", sorted.size()));

        if (limit == null || limit <= 0 || sorted.size() <= limit) {
            return sorted;
        }
        logDataProcessing("limit", "results limited", limit, 0);
        return List.copyOf(sorted.subList(0, limit));
    }


    @Override
    public String getUsage() {
        return "glob <pattern> [options]   (* matches within one path segment, ** is recursive)\n"
             + "  -p, --path <dir>        Directory to search (default: current directory)\n"
             + "  -l, --limit <n>         Maximum number of results\n"
             + "  -s, --sort <name|time|size>  Sort order (default: time)\n"
             + "  -r, --reverse           Reverse the sort order\n"
             + "  -d, --include-dirs      Include directories in the results\n"
             + "  -f, --full-path         Show absolute paths\n"
             + "      --max-depth <n>     Maximum directory depth\n"
             + "  -h, --help              Show this option list\n"
             + "  Options accept --flag=value or --flag value. Quote a pattern containing spaces.";
    }
}
