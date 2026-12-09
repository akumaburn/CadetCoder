package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.context.FilePathResolver;
import com.eonmux.cadetcoder.logging.SecurityOutcome;
import com.eonmux.cadetcoder.security.EnvironmentFileMask;
import com.eonmux.cadetcoder.security.SecurityValidator;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.UnifiedOutput;
import com.eonmux.cadetcoder.util.PlaceholderPath;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import com.eonmux.cadetcoder.util.TextFiles;
import picocli.CommandLine.*;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;

/**
 * Shows a range of one file with line numbers.
 *
 * <p>Finding the file and the rules that may refuse it live in {@link ReadTarget}, the range asked
 * for in {@link ReadRange}, and a file too large to hold in memory is shown by
 * {@link StreamedFileRead}.</p>
 */
@Command (name = "read", description = "Read file contents with line numbers")
public final class ReadCommand extends LoggingCommandSupport implements CommandRegistry.Command, CommandRegistry.InterruptibleCommand, Callable<Integer> {

    /** Above this many bytes a file is streamed rather than read whole. */
    private static final long STREAMING_THRESHOLD = 500L * 1024;

    /** Above this many bytes the caller is advised to read a range. */
    private static final long VERY_LARGE = 10L * 1024 * 1024;

    private static final String LOG_OPERATION = "File Read";

    @Parameters (index = "0", description = "The file path to read")
    private String filePath;

    private CommandRegistry.InterruptionContext interruptionContext;

    /** The run's file rules, which decide whether a path may be read and whether it is masked. */
    private final SecurityValidator rules;
    /** What a search for a file named by a placeholder or a partial name skips. */
    private final ProjectTreeWalk   treeWalk;
    /** The files the session has seen, which a file shown here joins. */
    private final ReadBeforeEdit    reads;

    /**
     * @param rules    the run's file rules, which decide whether a path may be read and whether
     *                 its values are masked
     * @param treeWalk what a search for a file named by a placeholder or a partial name skips
     * @param reads    the files the session has seen, which a file shown here joins
     */
    public ReadCommand(SecurityValidator rules, ProjectTreeWalk treeWalk, ReadBeforeEdit reads) {
        this.rules    = Objects.requireNonNull(rules, "rules");
        this.treeWalk = Objects.requireNonNull(treeWalk, "treeWalk");
        this.reads    = Objects.requireNonNull(reads, "reads");
    }

    @Override
    public void setInterruptionContext(CommandRegistry.InterruptionContext context) {
        this.interruptionContext = context;
    }

    /** @return the run's file rules, which decide whether a path may be read */
    SecurityValidator rules() {
        return rules;
    }

    @Option (names = {"-l", "--limit"}, description = "Number of lines to read")
    private Integer limit = ReadRange.DEFAULT_LIMIT;

    @Option (names = {"-o", "--offset"}, description = "Line number to start reading from (1-based)")
    private Integer offset = ReadRange.DEFAULT_OFFSET;

    /**
     * Runs one read, on an instance that has never run one before.
     *
     * <p>The registry builds a single {@code ReadCommand} and hands it every {@code read} for the
     * life of the session, so {@code limit} and {@code offset} are otherwise shared between runs.
     * Putting them back by hand here would be a second statement of the defaults the declarations
     * already make, and one that goes out of date the moment an option is added without anybody
     * remembering it.</p>
     *
     * @param args the argument vector
     * @return the exit code
     */
    @Override
    public int execute(String[] args) {
        ReadCommand invocation = new ReadCommand(rules, treeWalk, reads);
        invocation.interruptionContext = interruptionContext;
        return invocation.executeOnce(args);
    }

    private int executeOnce(String[] given) {
        startCommandLogging("read", given);

        // The command catalog advertises --limit=<n>/--offset=<n>, so accept that spelling as well
        // as the space-separated form. Without this the documented syntax was silently ignored and
        // the whole-file default read happened instead of the requested range.
        String[] args = CommandOptions.expandInlineValues(given, ReadRange.VALUE_OPTIONS);
        if (args.length == 0) {
            logErrorQuietly("execute", "No file path provided");
            OutputFormatter.printError("No file path provided");
            printUsage();
            completeCommandLogging(1);
            return 1;
        }

        String targetPath = args[0];
        addContext("filePath", targetPath);
        logStep("Parsing arguments", String.format("File: %s, Default limit: %d, Default offset: %d", targetPath, limit, offset));
        ReadRange range = ReadRange.parse(args, this);
        addContext("limit", range.limit());
        addContext("offset", range.offset());

        int result = readReportingFailure(targetPath, range);
        completeCommandLogging(result);
        return result;
    }

    private void printUsage() {
        OutputFormatter.printInfo("Usage: " + CommandUsage.render(getUsage()));
    }

    /** Reads the file, reporting a failure to read it with advice that fits the failure. */
    private int readReportingFailure(String targetPath, ReadRange range) {
        try {
            return readFile(targetPath, range);
        } catch (NoSuchFileException e) {
            return reportFailure(e, "File not found: " + e.getMessage(),
                                 "Try using a relative or absolute path, or check if the file exists.");
        } catch (AccessDeniedException e) {
            return reportFailure(e, "Access denied: " + e.getMessage(),
                                 "Check file permissions or try running with elevated privileges.");
        } catch (IOException e) {
            return reportFailure(e, "I/O error: " + e.getMessage(),
                                 "Check if the file is accessible and not corrupted.");
        } catch (UncheckedIOException | InvalidPathException e) {
            return reportFailure(e);
        }
    }

    private int reportFailure(Exception failure, String... advice) {
        logErrorQuietly("execute", "Error reading file", failure);
        OutputFormatter.printError("Error reading file: " + failure.getMessage());
        for (String line : advice) {
            OutputFormatter.printInfo(line);
        }
        printUsage();
        return 1;
    }

    private int readFile(String requested, ReadRange range) throws IOException {
        logStep("Starting file read", requested);
        String filePath = withPlaceholderReplaced(requested);

        // A dotenv file is shown with its values hidden, before the credential rule refuses it.
        // See EnvironmentFileMask.
        if (rules.isReadMasked(filePath)) {
            return readMasked(filePath, range);
        }
        Path path = new ReadTarget(this, rules, new FilePathResolver(treeWalk)).resolve(filePath);
        return path == null ? 1 : show(path, range);
    }

    /** The path to read in place of one written from an example, said aloud when it differs. */
    private String withPlaceholderReplaced(String requested) {
        String substitutedPath = PlaceholderPath.resolvedFile(
                requested, message -> logWarning("File search", message), treeWalk);
        if (substitutedPath.equals(requested)) {
            return requested;
        }
        logStep("Path substitution", "Substituted '" + requested + "' with '" + substitutedPath + "'");
        OutputFormatter.printInfo("Substituted path: '" + requested + "' → '" + substitutedPath + "'");
        return substitutedPath;
    }

    /** Shows the requested range of a file the rules allow. */
    private int show(Path path, ReadRange range) throws IOException {
        long    fileSize = Files.size(path);
        boolean streamed = fileSize > STREAMING_THRESHOLD;
        if (streamed) {
            warnAboutSize(fileSize);
        }
        if (reportedAsBinary(path)) {
            return 1;
        }
        OutputFormatter.printHeader("File: " + path);

        // The file is about to be put in front of whoever asked, which is what earns the right to
        // edit it later. Recorded here rather than at each of the several endings below, because a
        // record that is too generous only ever allows an edit; one that misses an ending refuses
        // an edit of a file the model is looking at. See ReadBeforeEdit.
        reads.sawContents(path);

        if (streamed) {
            return new StreamedFileRead(this, interruptionContext, path)
                    .show(range.firstLine(), (int) Math.min(range.lastLine(), Integer.MAX_VALUE));
        }
        return showWhole(path, fileSize, range);
    }

    private static void warnAboutSize(long fileSize) {
        OutputFormatter.printWarning("File is large (" + fileSize / 1024 + "KB). Using streaming mode.");
        if (fileSize > VERY_LARGE) {
            OutputFormatter.printWarning("File is very large. Consider using offset and limit parameters.");
        }
    }

    /**
     * Refuses a file whose contents are not text.
     *
     * <p>Whether a file can be shown is the same question grep, index and edit ask, and it is asked
     * in the same place, so read does not refuse a file those three handle.</p>
     *
     * @return whether it was refused, and the refusal printed
     */
    private boolean reportedAsBinary(Path path) throws IOException {
        if (TextFiles.isTextFile(path)) {
            return false;
        }
        logStep("Binary detection", "File is not text: " + path);
        OutputFormatter.printError("Cannot display file: binary content");
        OutputFormatter.printInfo("File path: " + path);
        return true;
    }

    /** Shows a range of a file small enough to read whole. */
    private int showWhole(Path path, long fileSize, ReadRange range) throws IOException {
        List<String> lines = TextFiles.readText(path).lines().toList();
        if (lines.isEmpty()) {
            logDebug(LOG_OPERATION, String.format("FILE: %s", path.toString()));
            logDebug(LOG_OPERATION, String.format("SIZE: %d bytes", fileSize));
            logDebug(LOG_OPERATION, "LINES: 0");
            logDebug(LOG_OPERATION, "CONTENT: <empty file>");
            OutputFormatter.printWarning("File is empty");
            return 0;
        }
        int startLine = range.firstLine();
        if (startLine > lines.size()) {
            return ShownLines.reportOffsetPastEnd(startLine, lines.size());
        }
        int             endLine = (int) Math.min(lines.size(), range.lastLine());
        NumberedListing listing = new NumberedListing(this);
        ShownLines.print(lines, startLine, endLine, listing::print);

        logDebug(LOG_OPERATION, String.format("FILE: %s", path.toString()));
        logDebug(LOG_OPERATION, String.format("SIZE: %d bytes", fileSize));
        logDebug(LOG_OPERATION, String.format("TOTAL_LINES: %d", lines.size()));
        logDebug(LOG_OPERATION, String.format("DISPLAYED_LINES: %d-%d", startLine, endLine));
        listing.logShownContent();
        ShownLines.reportShownRange(startLine, endLine, lines.size());
        return 0;
    }

    /**
     * Shows a dotenv file with every value hidden.
     *
     * <p>Nothing of the file's text reaches the debug log, and the read does not count as having
     * seen the file's contents, so it does not open the file to an edit.</p>
     *
     * @param filePath the file, which {@link SecurityValidator#isReadMasked} allowed
     * @param range    the lines to show
     * @return the exit code
     */
    private int readMasked(String filePath, ReadRange range) throws IOException {
        Path given = Paths.get(filePath);
        Path path  = given.isAbsolute()
                     ? given.normalize()
                     : Paths.get(System.getProperty("user.dir")).resolve(given).normalize();
        if (!Files.isRegularFile(path)) {
            OutputFormatter.printError("File not found: " + filePath);
            return 1;
        }
        if (!TextFiles.isTextFile(path)) {
            OutputFormatter.printError("Cannot display file: binary content");
            return 1;
        }
        logSecurityEvent("FILE_ACCESS_MASKED", "Credential file shown with its values hidden: "
                                               + path, SecurityOutcome.ALLOWED);
        List<String> lines = EnvironmentFileMask.masked(TextFiles.readText(path).lines().toList());

        OutputFormatter.printHeader("File: " + path);
        OutputFormatter.printInfo("This file holds credentials, so every value is hidden. Ask the "
                                  + "user for a value you need.");
        return showMasked(lines, range);
    }

    /** Shows the requested range of a file's masked lines, whole and unrecorded. */
    private static int showMasked(List<String> lines, ReadRange range) {
        if (lines.isEmpty()) {
            OutputFormatter.printWarning("File is empty");
            return 0;
        }
        int startLine = range.firstLine();
        if (startLine > lines.size()) {
            return ShownLines.reportOffsetPastEnd(startLine, lines.size());
        }
        int endLine = (int) Math.min(lines.size(), range.lastLine());
        ShownLines.print(lines, startLine, endLine,
                         (number, line) -> UnifiedOutput.print(numberedLine(number, line)));
        ShownLines.reportShownRange(startLine, endLine, lines.size());
        return 0;
    }

    /**
     * One line of the file as it is shown: its number, a bar, and the line exactly as it is.
     *
     * <h2>Why a bar</h2>
     *
     * <p>Two spaces separated the number from the line, so a line indented by three spaces showed
     * five, and a model copying it into {@code OLD:} could not tell which were the line's own. A
     * tab separates it unambiguously, but the terminal's tab stops then put the text at column 9 or
     * column 17 depending on how many digits the number had. After the bar every character is the
     * line's, and the bar is always at column 7.</p>
     *
     * @param number the line's number, counting from one
     * @param line   the line, without its line ending
     * @return the line to print, ending in a line separator
     */
    static String numberedLine(int number, String line) {
        return String.format("%6d│%s%n", number, line);
    }

    @Override
    public String getUsage() {
        return "read <file_path> [-l|--limit <lines>] [-o|--offset <start_line>]";
    }

    @Override
    public Integer call() {
        // Route the picocli path through execute() with reconstructed args so both entry points
        // share the same argument handling and command-logging lifecycle.
        List<String> argList = new ArrayList<>();
        if (filePath != null) {
            argList.add(filePath);
        }
        if (limit != null) {
            argList.add("--limit");
            argList.add(String.valueOf(limit));
        }
        if (offset != null) {
            argList.add("--offset");
            argList.add(String.valueOf(offset));
        }
        return execute(argList.toArray(new String[0]));
    }
}
