package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.logging.SecurityOutcome;
import com.eonmux.cadetcoder.security.Safeguards;
import com.eonmux.cadetcoder.security.WritePathPolicy;
import com.eonmux.cadetcoder.session.SessionStore;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.ExitCode;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import picocli.CommandLine.*;

import java.io.IOException;
import java.nio.file.*;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.function.Supplier;

/**
 * Writes content to a file, creating it or replacing what it holds.
 *
 * <p>The target is the path the caller named, verbatim. {@code write} keeps no backup, so sending
 * a write to a similarly named file would destroy data nobody named; a target that looks like a
 * mistake only earns a suggestion. The content reaches the disk through {@link StoppableWrite}, so
 * a reader never sees a partly written file, a replaced file keeps its permissions, and a large
 * write can be stopped between chunks.</p>
 *
 * <p>Not thread-safe: the registry reuses one instance, and a run keeps its state in fields.</p>
 */
@Command (name = "write", description = "Write content to a file")
public final class WriteCommand extends LoggingCommandSupport implements CommandRegistry.Command, CommandRegistry.InterruptibleCommand, Callable<Integer> {

    private final CommandLog log = new CommandLog(this::logStep, this::logWarning, this::logErrorQuietly);

    /** The run's safety policy: read-only mode, the file rules and the write policy. */
    private final Safeguards             safeguards;
    /** What the search for a file of the same name elsewhere skips. */
    private final ProjectTreeWalk        treeWalk;
    /** The run's session, saved before the file is written so the write can be undone. */
    private final Supplier<SessionStore> sessions;
    /** The files the session has seen, which a file overwritten must be among. */
    private final ReadBeforeEdit         reads;

    @Parameters (index = "0", description = "The file path to write to")
    private String filePath;

    private CommandRegistry.InterruptionContext interruptionContext;

    /**
     * @param safeguards the run's safety policy: read-only mode, the file rules and the write
     *                   policy
     * @param treeWalk   what the search for a file of the same name elsewhere skips
     * @param sessions   the run's session, saved before the file is written so the write can be
     *                   undone
     * @param reads      the files the session has seen, which a file overwritten must be among and
     *                   a file written joins
     */
    public WriteCommand(Safeguards safeguards, ProjectTreeWalk treeWalk,
                        Supplier<SessionStore> sessions, ReadBeforeEdit reads) {
        this.safeguards = Objects.requireNonNull(safeguards, "safeguards");
        this.treeWalk   = Objects.requireNonNull(treeWalk, "treeWalk");
        this.sessions   = Objects.requireNonNull(sessions, "sessions");
        this.reads      = Objects.requireNonNull(reads, "reads");
    }

    @Parameters (index = "1..*", description = "Content to write (or use -i for interactive input)")
    private String[] contentParts;

    @Option (names = {"-i", "--interactive"}, description = "Enter content interactively")
    private boolean interactive;

    @Option (names = {"-f", "--force"}, description = "Force overwrite without confirmation")
    private boolean force;

    @Override
    public void setInterruptionContext(CommandRegistry.InterruptionContext context) {
        this.interruptionContext = context;
    }

    /**
     * Writes the file. The command's log is closed however the write ends, an unexpected failure
     * on its way to the registry included.
     */
    @Override
    public int execute(String[] args) {
        startCommandLogging("write", args);
        int result = 1;
        try {
            result = parseAndWrite(args);
            return result;
        } finally {
            completeCommandLogging(result);
        }
    }

    private int parseAndWrite(String[] args) {
        logStep("Initializing write command");
        if (args == null || args.length == 0) {
            return rejectArguments("No file path provided");
        }
        logStep("Parsing arguments");
        WriteArguments   parsed        = WriteArguments.read(args, log);
        Optional<String> unknownOption = parsed.unknownOption();
        if (unknownOption.isPresent()) {
            return rejectArguments("Unknown option: " + unknownOption.get());
        }
        Optional<WriteRequest> request = parsed.request();
        if (request.isEmpty()) {
            return rejectArguments("No file path provided");
        }
        recordContext(request.get());
        return writeAndReport(request.get());
    }

    private int rejectArguments(String problem) {
        logErrorQuietly("execute", problem);
        OutputFormatter.printError(problem);
        OutputFormatter.printInfo("Usage: " + CommandUsage.render(getUsage()));
        return 1;
    }

    private void recordContext(WriteRequest request) {
        addContext("filePath", request.targetPath());
        addContext("interactive", request.interactive());
        addContext("force", request.force());
        if (!request.interactive()) {
            addContext("contentLength", request.content().length());
        }
    }

    private int writeAndReport(WriteRequest request) {
        try {
            return writeFile(request);
        } catch (NoSuchFileException e) {
            return reportFailure(e, "File or directory not found: " + e.getMessage(),
                                 "Check if the parent directory exists.");
        } catch (AccessDeniedException e) {
            return reportFailure(e, "Access denied: " + e.getMessage(),
                                 "Check file permissions or try running with elevated privileges.");
        } catch (IOException e) {
            return reportFailure(e, "I/O error: " + e.getMessage(),
                                 "Check if the file system is accessible and has sufficient space.");
        } catch (InvalidPathException e) {
            return reportFailure(e);
        }
    }

    private int reportFailure(Exception e, String... hints) {
        logErrorQuietly("execute", "Error writing file", e);
        OutputFormatter.printError("Error writing file: " + e.getMessage());
        for (String hint : hints) {
            OutputFormatter.printInfo(hint);
        }
        OutputFormatter.printInfo("Usage: " + CommandUsage.render(getUsage()));
        return 1;
    }

    private int writeFile(WriteRequest request) throws IOException {
        logStep("Starting file write", request.targetPath());
        ContentLimit limit = ContentLimit.configured(safeguards.settings());
        if (!new WriteRequestCheck(log, getUsage(), limit).passes(request)
            || isBlocked(request.targetPath())) {
            return 1;
        }
        // Resolved verbatim, not through FilePathResolver: on a single partial match that helper
        // returns a different existing file, which for a write means overwriting a file the caller
        // never named.
        logStep("Resolving file path", request.targetPath());
        Path currentDir = Paths.get(System.getProperty("user.dir"));
        Path path       = resolveVerbatim(request.targetPath(), currentDir);
        if (!isWriteAllowed(path)) {
            return 1;
        }
        sessions.get().saveState();
        return writeTo(path, request, currentDir);
    }

    /**
     * Applies the read-only switch and the security policy, which owns the system-directory and
     * dangerous-path rules; containment in the project is checked on the resolved path afterwards.
     */
    private boolean isBlocked(String targetPath) {
        if (safeguards.readOnly().isEnabled()) {
            logErrorQuietly("writeFile", "Read-only mode is enabled");
            safeguards.readOnly().refuse("write file");
            return true;
        }
        logStep("Performing security validation");
        if (!safeguards.rules().isFileAccessAllowed(targetPath)) {
            logSecurityEvent("FILE_WRITE_BLOCKED", "File write blocked by security policy: " + targetPath, SecurityOutcome.BLOCKED);
            OutputFormatter.printError("Access denied: File write blocked by security policy");
            OutputFormatter.printInfo("File path: " + targetPath);
            return true;
        }
        logSecurityEvent("FILE_WRITE_ALLOWED", "File write allowed: " + targetPath, SecurityOutcome.ALLOWED);
        return false;
    }

    private boolean isWriteAllowed(Path path) {
        WritePathPolicy.Decision decision = new FileQuestion(safeguards).decideWrite("write", path);
        if (!decision.isAllowed()) {
            logSecurityEvent("FILE_WRITE_VALIDATION", decision + ": " + path, SecurityOutcome.BLOCKED);
            OutputFormatter.printError(WritePathPolicy.reasonFor(decision, path));
            return false;
        }
        logSecurityEvent("FILE_WRITE_VALIDATION", "Path: " + path, SecurityOutcome.ALLOWED);
        return true;
    }

    private int writeTo(Path path, WriteRequest request, Path currentDir) throws IOException {
        boolean fileExists = Files.exists(path);
        // Overwriting a file nobody has read replaces contents the model never saw with what it
        // imagined they were, and unlike a failed search-and-replace it succeeds. See ReadBeforeEdit.
        String unread = reads.reasonNotToChange(path, "write");
        if (unread != null) {
            OutputFormatter.printError(unread);
            return 1;
        }
        if (!fileExists) {
            new SameNameSuggestions(log, treeWalk).print(path, currentDir);
        }
        if (fileExists && !OverwriteConsent.isGiven(path, request, safeguards.settings())) {
            // The file on disk is still the one that was there, so success would be a lie that
            // `write config.json ... && deploy` acts on.
            return ExitCode.INTERRUPTED;
        }
        Optional<String> content = contentFor(request);
        if (content.isEmpty() || !new StoppableWrite(log, this::isStopRequested).write(path, content.get())) {
            return 1;
        }
        reads.sawContents(path);
        String outcome = (fileExists ? "File overwritten: " : "File created: ") + path;
        logStep("File operation complete", outcome);
        OutputFormatter.printSuccess(outcome);
        return 0;
    }

    private Optional<String> contentFor(WriteRequest request) {
        if (!request.interactive()) {
            return Optional.of(request.content());
        }
        Optional<String> typed = new TypedContent(log, this::isStopRequested).read(ContentLimit.configured(safeguards.settings()));
        typed.ifPresent(text -> addContext("contentLength", text.length()));
        return typed;
    }

    private boolean isStopRequested() {
        return interruptionContext != null && interruptionContext.isInterrupted();
    }

    @Override
    public String getUsage() {
        return "write <file_path> [content] [-i|--interactive] [-f|--force]";
    }

    @Override
    public Integer call() throws IOException {
        String content = contentParts != null ? String.join(" ", contentParts) : "";
        return writeFile(new WriteRequest(filePath, content, interactive, force));
    }

    /**
     * Resolves a relative path against the working directory and collapses {@code ..} segments,
     * so that containment is checked on a normalized path. Nothing else: no project search and no
     * name substitution.
     */
    private static Path resolveVerbatim(String targetPath, Path currentDir) {
        Path path = Paths.get(targetPath);
        return (path.isAbsolute() ? path : currentDir.resolve(path)).normalize();
    }
}
