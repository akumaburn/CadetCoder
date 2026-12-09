package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.UiConfig;
import com.eonmux.cadetcoder.security.SecurityValidator;
import com.eonmux.cadetcoder.ui.ActiveThemes;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.PlaceholderPath;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import picocli.CommandLine;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@CommandLine.Command (
        name = "grep",
        description = "Search file contents with a regular expression"
)
public final class GrepCommand extends LoggingCommandSupport implements CommandRegistry.Command, CommandRegistry.InterruptibleCommand, java.util.concurrent.Callable<Integer> {

    private CommandRegistry.InterruptionContext interruptionContext;

    @Override
    public void setInterruptionContext(CommandRegistry.InterruptionContext context) {
        this.interruptionContext = context;
    }

    /** The file rules every file is put to, and what the walk skips. */
    private final FileAccess             access;
    /** The interface settings, which say whether a match is highlighted. */
    private final UiConfig ui;
    /** The themes in force in the run; a match is highlighted in the console's. */
    private final ActiveThemes           themes;

    /**
     * @param rules    the run's file rules, which every file is put to
     * @param treeWalk what the walk skips, and what a placeholder path is resolved past
     * @param ui       the interface settings, which say whether a match is highlighted
     * @param themes   the themes in force in the run; a match is highlighted in the console's
     */
    public GrepCommand(SecurityValidator rules, ProjectTreeWalk treeWalk,
                       UiConfig ui, ActiveThemes themes) {
        this(new FileAccess(rules, treeWalk), ui, themes);
    }

    private GrepCommand(FileAccess access, UiConfig ui, ActiveThemes themes) {
        this.access = access;
        this.ui     = Objects.requireNonNull(ui, "ui");
        this.themes = Objects.requireNonNull(themes, "themes");
    }

    @CommandLine.Parameters (index = "0..*", description = "Regular expression pattern to search for (multiple words will be joined)")
    private String[] patternParts;

    @CommandLine.Option (names = {"-p", "--path"}, description = "Path to search in (default: current directory)")
    private String searchPath = ".";

    // --include has no short flag: conventional grep -i means ignore-case, which is now
    // (re)assigned to -i/--ignore-case below. The include glob is matched against the path
    // relative to the search root, so patterns like **/*.java work as well as bare *.java.
    @CommandLine.Option (names = {"--include"}, description = "File path glob to include, matched relative to the search path (e.g., *.java, **/*.txt)")
    private String includePattern;

    @CommandLine.Option (names = {"-e", "--exclude"}, description = "File path glob to exclude, matched relative to the search path (e.g., *.log, **/*.tmp)")
    private String excludePattern;

    @CommandLine.Option (names = {"-c", "--count"}, description = "Show only count of matches per file")
    private boolean countOnly;

    @CommandLine.Option (names = {"-l", "--files-with-matches"},
                         description = "Show only names of files containing matches")
    private boolean filesOnly;

    // Line numbers are shown by default. The option is negatable so users can turn them off
    // with --no-line-number; -n/--line-number keeps the default-on behavior (honest flag,
    // no change to existing output).
    @CommandLine.Option (names = {"-n", "--line-number"}, negatable = true,
                         description = "Show line numbers with output lines (on by default; use --no-line-number to disable)")
    private boolean showLineNumbers = true;

    // GNU grep's -E and -P choose its extended or Perl syntax. Java's expressions are already
    // both, so the flags are accepted and change nothing. Refusing them cost a turn each time a
    // model wrote `grep -nP '\r'`, and the search it retried without them was the same search.
    @CommandLine.Option (names = {"-E", "--extended-regexp", "-P", "--perl-regexp"},
                         description = "Accepted for GNU grep compatibility; patterns are always extended")
    private boolean extendedSyntax;

    @CommandLine.Option (names = {"-v", "--invert-match"}, description = "Select non-matching lines")
    private boolean invertMatch;

    @CommandLine.Option (names = {"-w", "--word"}, description = "Match whole words only")
    private boolean wholeWord;

    @CommandLine.Option (names = {"-x", "--line"}, description = "Match whole lines only")
    private boolean wholeLine;

    @CommandLine.Option (names = {"--case-sensitive"}, description = "Case sensitive matching (default)")
    private boolean caseSensitive = true;

    /** Whether {@code --case-sensitive} was actually typed, which the field above cannot say. */
    private boolean caseSensitiveAsked;

    // -i now means ignore-case, matching conventional grep. -I is retained as an alias for
    // backward compatibility with existing callers/scripts.
    @CommandLine.Option (names = {"-i", "-I", "--ignore-case"}, description = "Case insensitive matching")
    private boolean ignoreCase;

    @CommandLine.Option (names = {"-A", "--after-context"},
                         description = "Show this many lines after each match")
    private int afterContext;

    @CommandLine.Option (names = {"-B", "--before-context"},
                         description = "Show this many lines before each match")
    private int beforeContext;

    @CommandLine.Option (names = {"-C", "--context"},
                         description = "Show this many lines either side of each match")
    private int aroundContext;

    @CommandLine.Option (names = {"--column"},
                         description = "Show the column where the first match on each line starts")
    private boolean showColumns;

    @CommandLine.Option (names = {"--max-depth"}, description = "Maximum directory depth to search")
    private int maxDepth = Integer.MAX_VALUE;

    @CommandLine.Option (names = {"-h", "--help"}, usageHelp = true, description = "Show this help message")
    private boolean helpRequested;


    /**
     * The directory an argument vector asks {@code grep} to search, when it names one.
     *
     * <p>For the check that runs before the command, which asks the person about a directory the
     * file rules refuse. Reads {@code -p}, {@code --path} and {@code --path=}, as the options are
     * parsed; a later one wins.</p>
     *
     * @param args the argument vector
     * @return the directory as written, or {@code null} when the search is of the working directory
     */
    static String searchRoot(String[] args) {
        return GrepScope.rootNamedIn(args);
    }

    /**
     * Runs the search picocli has already bound into this instance.
     *
     * <p>The argument vector is rebuilt from the bound fields and handed to {@link #execute}, so
     * this path shares the same command-logging lifecycle, checks and per-exception messages as the
     * registry's. Options come first, then a {@code --}, so a pattern beginning with '-' stays a
     * pattern.</p>
     */
    @Override
    public Integer call() {
        List<String> argv = new ArrayList<>();
        appendOption(argv, "--path", ".".equals(searchPath) ? null : searchPath);
        appendOption(argv, "--include", includePattern);
        appendOption(argv, "--exclude", excludePattern);
        argv.addAll(flagsGiven());
        appendOption(argv, "--after-context", positive(afterContext));
        appendOption(argv, "--before-context", positive(beforeContext));
        appendOption(argv, "--context", positive(aroundContext));
        appendOption(argv, "--max-depth",
                     maxDepth == Integer.MAX_VALUE ? null : Integer.toString(maxDepth));
        argv.add("--");
        if (patternParts != null) {
            Collections.addAll(argv, patternParts);
        }
        return execute(argv.toArray(new String[0]));
    }

    /** The on/off options this run differs from the defaults by, in the order they are written. */
    private List<String> flagsGiven() {
        Map<String, Boolean> flags = new LinkedHashMap<>();
        flags.put("--count", countOnly);
        flags.put("--files-with-matches", filesOnly);
        flags.put("--no-line-number", !showLineNumbers);
        flags.put("--invert-match", invertMatch);
        flags.put("--word", wholeWord);
        flags.put("--line", wholeLine);
        flags.put("--ignore-case", ignoreCase);
        flags.put("--column", showColumns);
        return flags.entrySet().stream()
                    .filter(Map.Entry::getValue)
                    .map(Map.Entry::getKey)
                    .collect(Collectors.toList());
    }

    /** Appends an option and its value to an argument vector, when there is a value. */
    private static void appendOption(List<String> argv, String option, String value) {
        if (value != null) {
            argv.add(option);
            argv.add(value);
        }
    }

    /** A count as an option value, or {@code null} when it asks for nothing. */
    private static String positive(int count) {
        return count > 0 ? Integer.toString(count) : null;
    }

    /**
     * Runs one search, on an instance that has never run one before.
     *
     * <p>The registry builds a single {@code GrepCommand} and hands it every {@code grep} for the
     * life of the session, so every field of this class -- the parsed options, the compiled
     * matchers, the lists of files the walk could not read or the denylist refused -- is otherwise
     * shared between runs. Putting each field back by hand before parsing is a second statement of
     * the defaults the declarations already make, and a second statement drifts: leave the
     * credential files a search refused uncleared, and the next search announces files it never
     * looked at, in directories it never entered, with the count growing every run. So each run
     * gets a fresh instance.</p>
     *
     * @param args the argument vector
     * @return the exit code
     */
    @Override
    public int execute(String[] args) {
        GrepCommand invocation = new GrepCommand(access, ui, themes);
        invocation.interruptionContext = interruptionContext;
        return invocation.executeOnce(args);
    }

    /** How many lines either side of each match this run asked for. */
    private GrepContext wantedContext() {
        return GrepContext.asked(beforeContext, afterContext, aroundContext);
    }

    private int executeOnce(String[] args) {
        try {
            startCommandLogging("grep", args);
            logStep("Initializing grep command");
            OptionalInt parsed = parsed(args);
            if (parsed.isPresent()) {
                return parsed.getAsInt();
            }
            if (patternParts == null || patternParts.length == 0) {
                return missingPattern();
            }
            return searchedFor(cleanedPattern());
        } catch (NoSuchFileException e) {
            return notFound(e);
        } catch (IOException e) {
            FileSystemFailure.report(this, e);
            return finished(1);
        } catch (IllegalArgumentException e) {
            return failed(e);
        }
    }

    /** Says that the search path is not there, and what to use instead when it is a stand-in. */
    private int notFound(NoSuchFileException e) {
        FileSystemFailure.report(this, e);
        if (PlaceholderPath.looksLikeStandIn(searchPath)) {
            OutputFormatter.printInfo("You used what appears to be a placeholder path. Try using an actual path like 'src' or '.'");
        }
        return finished(1);
    }

    /** Says that the run could not go ahead, for a reason other than the file system's. */
    private int failed(IllegalArgumentException e) {
        // A path the file system cannot represent, such as one holding a NUL character.
        logErrorQuietly("execute", "Grep command execution failed", e);
        OutputFormatter.printError("Error executing grep command: " + e.getMessage());
        OutputFormatter.printInfo("Usage: " + CommandUsage.render(getUsage()));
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
            // Asked of the parse rather than of the field. `caseSensitive` DEFAULTS to true and the
            // flag can only ever set it to true, so the field cannot tell a run that asked for case
            // sensitivity from one that said nothing -- which is why the conflict has to be read
            // off what was actually typed.
            caseSensitiveAsked = new CommandLine(this).parseArgs(args)
                                                      .hasMatchedOption("--case-sensitive");
        } catch (CommandLine.ParameterException e) {
            // The user-facing line is picocli's own sentence, followed by the usage text.
            // Reporting through logError as well printed a second, developer-shaped line above it
            // -- naming the internal operation and the Java exception class -- and, before that, a
            // stack trace.
            logErrorQuietly("execute", "Command line parsing failed", e);
            OutputFormatter.printError(e.getMessage());
            OutputFormatter.printInfo("Usage: " + CommandUsage.render(getUsage()));
            return OptionalInt.of(finished(1));
        }
        if (!helpRequested) {
            return OptionalInt.empty();
        }
        logStep("Help requested, displaying usage");
        // The same text `help grep` shows. Two spellings of one command's options, reachable by two
        // routes, is one to keep in step for no gain.
        OutputFormatter.println(CommandUsage.render(getUsage()));
        return OptionalInt.of(finished(0));
    }

    /** Closes this run's log with an exit code, and returns it. */
    private int finished(int exitCode) {
        completeCommandLogging(exitCode);
        return exitCode;
    }

    private int missingPattern() {
        logErrorQuietly("execute", "Missing required parameter: pattern");
        OutputFormatter.printError("Missing required parameter: pattern");
        OutputFormatter.printInfo("Usage: " + CommandUsage.render(getUsage()));
        return finished(1);
    }

    /** The pattern parts as one expression, with the quoting a model adds taken back off. */
    private String cleanedPattern() {
        String pattern = GrepPattern.withBarsAsAlternation(
                String.join(" ", GrepPattern.cleaned(patternParts, this)));
        logStep("Pattern parsing", "Final pattern: '" + pattern + "'");
        return pattern;
    }

    /**
     * Checks what the run asked for, then searches.
     *
     * @param pattern the cleaned pattern
     * @return the exit code
     * @throws IOException if the walk cannot start
     */
    private int searchedFor(String pattern) throws IOException {
        substitutePlaceholderPath();
        GrepExpression expression = new GrepExpression(wholeWord, wholeLine,
                                                       caseSensitive && !ignoreCase);
        logConfiguration(pattern, expression);

        GrepScopeRequest request = new GrepScopeRequest(searchPath, includePattern, excludePattern,
                                                        maxDepth).checked(this);
        searchPath = request.searchPath();
        GrepMatching matching = new GrepMatching(invertMatch, countOnly, filesOnly, wantedContext())
                .withOneOutputShape(this);
        warnOfCaseConflict();

        Pattern             regexPattern = timedCompile(expression, pattern);
        Optional<GrepScope> scope        = request.compiled(this);
        if (scope.isEmpty()) {
            return finished(1);
        }
        logStep("Beginning file search", String.format("Max depth: %d", scope.get().maxDepth()));
        return searched(new GrepSearch(scope.get(), matching, access,
                                       new GrepSearch.Caller(this::shouldInterrupt, this)),
                        matching, pattern, regexPattern);
    }

    /**
     * The pattern compiled, with how long that took recorded.
     *
     * <p>No failing branch: a pattern that does not compile as an expression is searched for as
     * plain text instead. See {@link GrepExpression}.</p>
     */
    private Pattern timedCompile(GrepExpression expression, String pattern) {
        long    compileStartTime = System.currentTimeMillis();
        Pattern regexPattern     = expression.compile(pattern);
        logPerformance("Pattern compilation", System.currentTimeMillis() - compileStartTime);
        return regexPattern;
    }

    /** Swaps a placeholder search path, such as {@code <path>}, for a directory that exists. */
    private void substitutePlaceholderPath() {
        String originalPath = searchPath;
        searchPath = PlaceholderPath.resolvedDirectory(
                searchPath, message -> logWarning("Directory search", message), access.treeWalk());
        if (!searchPath.equals(originalPath)) {
            logStep("Path substitution", "Substituted '" + originalPath + "' with '" + searchPath + "'");
            OutputFormatter.printInfo("Substituted path: '" + originalPath + "' → '" + searchPath + "'");
        }
    }

    private void logConfiguration(String pattern, GrepExpression expression) {
        logStep("Grep configuration", String.format("Pattern: '%s', Path: %s, Case sensitive: %b, Include: %s, Exclude: %s",
            pattern, searchPath, expression.caseSensitive(), includePattern, excludePattern));
        logStep("Grep options", String.format("Count only: %b, Files only: %b, Line numbers: %b, Invert: %b, Whole word: %b",
            countOnly, filesOnly, showLineNumbers, invertMatch, wholeWord));
        GrepContext context = wantedContext();
        logStep("Grep context", String.format("Before: %d, After: %d, Columns: %b",
            context.before(), context.after(), showColumns));
    }

    /**
     * Says so when both {@code --case-sensitive} and {@code --ignore-case} were given.
     *
     * <p>Asked of what the user TYPED, not of what has since been normalised. Asked of the
     * normalised value, one half of the conflict had already been erased, the condition could never
     * hold, and {@code grep foo --case-sensitive --ignore-case} searched case-insensitively without
     * a word about the flag it had discarded.</p>
     */
    private void warnOfCaseConflict() {
        if (!caseSensitiveAsked || !ignoreCase) {
            return;
        }
        logWarning("validateParameters", "Both case-sensitive and ignore-case options specified");
        OutputFormatter.printWarning("Both --case-sensitive and --ignore-case options specified");
        OutputFormatter.printInfo("Using --ignore-case option (case insensitive search)");
    }

    /**
     * Walks the scope, then reports what it found, what it missed, and whether it finished.
     *
     * @param search       the walk to run
     * @param matching     what counts as a match, and the shape of the output
     * @param pattern      what was looked for, as the caller sees it
     * @param regexPattern what was looked for, compiled
     * @return the exit code
     * @throws IOException if the walk cannot start
     */
    private int searched(GrepSearch search, GrepMatching matching, String pattern,
                         Pattern regexPattern) throws IOException {
        Map<Path, List<GrepMatch>> results = timedWalk(search, regexPattern);
        GrepReport                 report  = new GrepReport(matching, lineFormat(), this);
        return finished(report.concluded(search, results, pattern, searchPath));
    }

    /** Runs the walk, and records how long it took and how many files it found something in. */
    private Map<Path, List<GrepMatch>> timedWalk(GrepSearch search, Pattern regexPattern)
            throws IOException {
        long                       searchStartTime = System.currentTimeMillis();
        Map<Path, List<GrepMatch>> results         = search.matches(regexPattern);
        long                       searchDuration  = System.currentTimeMillis() - searchStartTime;
        logPerformance("File search", searchDuration);
        logDataProcessing("search", "files with matches", results.size(), searchDuration);
        return results;
    }

    /** How each result line is written, with colour as the configuration has it. */
    private GrepLineFormat lineFormat() {
        return new GrepLineFormat(showLineNumbers, showColumns, ui.isColorEnabled(),
                                  themes.consoleTheme());
    }

    /**
     * Checks if the command should be interrupted
     * @return true if the command should be interrupted
     */
    @Override
    public boolean shouldInterrupt() {
        return CommandRegistry.InterruptibleCommand.stopWasAsked(interruptionContext);
    }


    @Override
    public String getUsage() {
        // The option list is spelled out rather than hidden behind "[options]": `/help grep` renders
        // getUsage(), and picocli's real table was only reachable via `grep -h`.
        return "grep <pattern> [options]   (recursive by default)\n"
             + "  -p, --path <dir>        Directory to search (default: current directory)\n"
             + "      --include <glob>    Only these files, relative to --path (e.g. **/*.java)\n"
             + "  -e, --exclude <glob>    Skip these files (e.g. **/*.log)\n"
             + "      --max-depth <n>     Maximum directory depth\n"
             + "  -i, --ignore-case       Case-insensitive, or -I; --case-sensitive is the default\n"
             + "  -w, --word              Match whole words only\n"
             + "  -x, --line              Match whole lines only\n"
             + "  -v, --invert-match      Select NON-matching lines\n"
             + "  -n, --line-number       Show line numbers -- the default, so this changes\n"
             + "                          nothing; --no-line-number is what omits them\n"
             + "  -E, -P                  Accepted and change nothing: patterns are always\n"
             + "                          extended, with POSIX classes such as [[:space:]]\n"
             + "  -c, --count             Only the match count per file\n"
             + "  -l, --files-with-matches  Only the names of matching files\n"
             + "  -A, --after-context <n>   Also show n lines after each match\n"
             + "  -B, --before-context <n>  Also show n lines before each match\n"
             + "  -C, --context <n>         Also show n lines either side of each match\n"
             + "      --column            Show where in the line the first match starts\n"
             + "  A surrounding line is numbered with a dash; a matching line keeps the colon,\n"
             + "  and -- marks a gap between two groups.\n"
             + "  -h, --help              Show this option list\n"
             + "  Options accept --flag=value or --flag value. Quote a pattern containing spaces.";
    }
}
