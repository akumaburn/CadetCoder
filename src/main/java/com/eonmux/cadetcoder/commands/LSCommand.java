package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.security.SecurityValidator;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import picocli.CommandLine;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.regex.PatternSyntaxException;

@CommandLine.Command (
        name = "ls",
        description = "List files and directories"
)
public final class LSCommand extends LoggingCommandSupport implements CommandRegistry.Command, CommandRegistry.InterruptibleCommand, java.util.concurrent.Callable<Integer> {

    @CommandLine.Parameters (index = "0", defaultValue = ".", description = "Directory path to list")
    private String path;

    @CommandLine.Option (names = {"-a", "--all"}, description = "Include hidden files (starting with .)")
    private boolean showAll;

    @CommandLine.Option (names = {"-l", "--long"}, description = "Use long listing format")
    private boolean longFormat;

    @CommandLine.Option (names = {"-r", "--reverse"}, description = "Reverse order while sorting")
    private boolean reverseSort;

    @CommandLine.Option (names = {"-t", "--time"}, description = "Sort by modification time")
    private boolean sortByTime;

    @CommandLine.Option (names = {"-S", "--size"}, description = "Sort by file size")
    private boolean sortBySize;

    @CommandLine.Option (names = {"-R", "--recursive"}, description = "List subdirectories recursively")
    private boolean recursive;

    @CommandLine.Option (names = {"-d", "--dirs-first"}, description = "List directories before files")
    private boolean dirsFirst;

    @CommandLine.Option (names = {"-i", "--ignore"}, description = "Glob patterns to ignore", arity = "0..*")
    private List<String> ignorePatterns = new ArrayList<>();

    @CommandLine.Option (names = {"--max-depth"}, description = "Maximum depth for recursive listing")
    private int maxDepth = Integer.MAX_VALUE;

    @CommandLine.Option (names = {"-h", "--help"}, usageHelp = true, description = "Show this help message")
    private boolean helpRequested;


    /** Where the parameter checks are recorded in the command's log. */
    private static final String CHECKS = "validateParameters";

    private CommandRegistry.InterruptionContext interruptionContext;

    /** The file rules a path is put to, and what a recursive listing skips. */
    private final FileAccess access;

    /** The time each entry's age is counted to, and the zone a date is written in. */
    private final Clock clock;

    /**
     * @param rules    the run's file rules, which a path is put to before it is listed
     * @param treeWalk what a recursive listing skips, and what a placeholder is resolved past
     * @param clock    the time each entry's age is counted to, and the zone a date is written in
     */
    public LSCommand(SecurityValidator rules, ProjectTreeWalk treeWalk, Clock clock) {
        this(new FileAccess(rules, treeWalk), Objects.requireNonNull(clock, "clock"));
    }

    private LSCommand(FileAccess access, Clock clock) {
        this.access = access;
        this.clock  = clock;
    }

    @Override
    public void setInterruptionContext(CommandRegistry.InterruptionContext context) {
        this.interruptionContext = context;
    }

    /**
     * Checks if the command should be interrupted
     * @return true if the command should be interrupted
     */
    @Override
    public boolean shouldInterrupt() {
        return CommandRegistry.InterruptibleCommand.stopWasAsked(interruptionContext);
    }

    /**
     * Runs one listing, on an instance that has never run one before.
     *
     * <p>The registry builds a single {{@code LSCommand}} and hands it every {{@code ls}} for the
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
        LSCommand invocation = new LSCommand(access, clock);
        invocation.interruptionContext = interruptionContext;
        return invocation.executeOnce(args);
    }

    /**
     * Runs the listing. The command's log is closed however the listing ends, an unexpected
     * failure on its way to the registry included.
     */
    private int executeOnce(String[] args) {
        startCommandLogging("ls", args);
        int result = 1;
        try {
            result = listedReportingFailure(args);
            return result;
        } finally {
            completeCommandLogging(result);
        }
    }

    private int listedReportingFailure(String[] args) {
        try {
            logStep("Initializing ls command");

            // An empty argv is still a real invocation and is parsed like any other: it is how a
            // bare "ls" asks for the current directory. Only a null one skips parsing, because
            // then picocli has already bound the fields.
            OptionalInt parsed = args == null ? OptionalInt.empty() : parsed(args);
            if (parsed.isPresent()) {
                return parsed.getAsInt();
            }
            return listed();
        } catch (IOException e) {
            FileSystemFailure.report(this, e);
            return 1;
        } catch (IllegalArgumentException | DirectoryIteratorException e) {
            // A path the file system cannot represent, or a directory whose listing failed while
            // it was being read.
            logErrorQuietly("execute", "LS command execution failed", e);
            OutputFormatter.printError("Error executing ls command: " + e.getMessage());
            OutputFormatter.printInfo("Usage: " + CommandUsage.render(getUsage()));
            return 1;
        }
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
            logStep("Parsing command line arguments");
            new CommandLine(this).parseArgs(args);
        } catch (CommandLine.ParameterException e) {
            // Reported the same way grep and glob report it: picocli's own sentence, marked as an
            // error, followed by this command's own option list -- the one `help ls` renders.
            logErrorQuietly("execute", "Command line parsing failed", e);
            OutputFormatter.printError(e.getMessage());
            OutputFormatter.printInfo("Usage: " + CommandUsage.render(getUsage()));
            return OptionalInt.of(1);
        }
        if (!helpRequested) {
            return OptionalInt.empty();
        }
        logStep("Help requested, displaying usage");
        // The same text `help ls` shows. Two spellings of one command's options, reachable by two
        // routes, is one to keep in step for no gain.
        OutputFormatter.println(CommandUsage.render(getUsage()));
        return OptionalInt.of(0);
    }

    /**
     * Checks what the run asked for, then lists it.
     *
     * @return the exit code
     * @throws IOException if what is listed cannot be read, or the person asked for it to stop
     */
    private int listed() throws IOException {
        if (path == null) {
            path = ".";
        }
        addContext("path", path);
        addContext("recursive", recursive);
        addContext("longFormat", longFormat);
        addContext("showAll", showAll);
        checkParameters();

        // Enforce the same project-boundary / sensitive-file policy the other filesystem commands
        // use, so the model cannot enumerate arbitrary absolute paths outside the project root.
        ListingTarget listed = new ListingTarget(this, access);
        if (!listed.accessAllowed(path)) {
            return 1;
        }
        logStep("Resolving path", path);
        Optional<Path> target = listed.resolved(path);
        if (target.isEmpty()) {
            return 1;
        }
        addContext("targetPath", target.get().toString());
        list(target.get());
        return 0;
    }

    /** Lists a directory, flat or recursively, or shows a file on its own. */
    private void list(Path target) throws IOException {
        logStep("Setting up ignore matchers");
        ListingScope scope = new ListingScope(showAll, ignoreMatchers(), maxDepth, access.treeWalk());
        if (!Files.isDirectory(target)) {
            logStep("Displaying single file", target.toString());
            ListingFormat.SHORT.print(
                    new ListingEntry(target, Files.readAttributes(target, BasicFileAttributes.class)),
                    clock);
            return;
        }
        logStep("Listing directory", target.toString());
        ListingPrinter printer = new ListingPrinter(
                new ListingOrder(sortByTime, sortBySize, dirsFirst, reverseSort),
                longFormat ? ListingFormat.LONG : ListingFormat.SHORT, clock);
        DirectoryListing listing = new DirectoryListing(scope, printer, this::shouldInterrupt, this);
        if (recursive) {
            logStep("Performing recursive listing", "Max depth: " + maxDepth);
            listing.listRecursively(target);
        } else {
            listing.list(target);
        }
    }

    /** The {@code --ignore} globs compiled, leaving out any that do not compile. */
    private List<PathMatcher> ignoreMatchers() {
        List<PathMatcher> matchers = new ArrayList<>();
        FileSystem        fs       = FileSystems.getDefault();
        for (String pattern : ignorePatterns) {
            try {
                matchers.add(fs.getPathMatcher("glob:" + pattern));
            } catch (PatternSyntaxException e) {
                OutputFormatter.printWarning("Invalid ignore pattern: " + pattern);
            }
        }
        return matchers;
    }

    /**
     * Checks the parameters, correcting what has an obvious usable reading and saying so: an empty
     * path is the current directory and a negative depth is no limit.
     */
    private void checkParameters() {
        if (path == null || path.trim().isEmpty()) {
            logErrorQuietly(CHECKS, "Path is empty");
            OutputFormatter.printError("Path cannot be empty");
            OutputFormatter.printInfo("Using current directory (.) as fallback");
            path = ".";
        }
        if (maxDepth < 0) {
            logWarning(CHECKS, "Invalid max depth: " + maxDepth);
            OutputFormatter.printWarning("Max depth cannot be negative, using unlimited depth");
            maxDepth = Integer.MAX_VALUE;
        }
        for (String pattern : ignorePatterns) {
            checkIgnorePattern(pattern);
        }
    }

    /** Warns about an {@code --ignore} glob that is empty or does not compile. */
    private void checkIgnorePattern(String pattern) {
        if (pattern == null || pattern.trim().isEmpty()) {
            logWarning(CHECKS, "Empty ignore pattern");
            OutputFormatter.printWarning("Empty ignore pattern will be ignored");
            return;
        }
        try {
            FileSystems.getDefault().getPathMatcher("glob:" + pattern);
        } catch (PatternSyntaxException e) {
            logWarning(CHECKS, "Invalid ignore pattern: " + pattern);
            OutputFormatter.printWarning("Invalid ignore pattern: " + pattern + " - " + e.getMessage());
            OutputFormatter.printInfo("Pattern will be ignored. Use valid glob patterns like *.java or *.txt");
        }
    }

    @Override
    public Integer call() {
        return execute(null);
    }


    @Override
    public String getUsage() {
        return "ls [path] [options]   (path defaults to the current directory)\n"
             + "  -a, --all               Include hidden files\n"
             + "  -l, --long              Long listing format\n"
             + "  -R, --recursive         List subdirectories recursively\n"
             + "      --max-depth <n>     Maximum depth when recursing\n"
             + "  -t, --time              Sort by modification time\n"
             + "  -S, --size              Sort by file size\n"
             + "  -r, --reverse           Reverse the sort order\n"
             + "  -d, --dirs-first        List directories before files\n"
             + "  -i, --ignore <glob>...  Glob patterns to skip\n"
             + "  -h, --help              Show this option list\n"
             + "  Options accept --flag=value or --flag value.";
    }
}
