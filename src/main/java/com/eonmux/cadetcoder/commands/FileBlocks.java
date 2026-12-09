package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.context.FilePathResolver;
import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.security.WritePathPolicy;
import com.eonmux.cadetcoder.session.SessionStore;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.AtomicFileWrite;
import com.eonmux.cadetcoder.util.FailureReason;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The file blocks of an {@code edit} reply, written to the project.
 *
 * <p>A reply carries one fenced block per file, each under the file's name. A block written in the
 * {@code SEARCH}/{@code REPLACE} format is applied against the file on disk so only the targeted
 * lines change; any other block is the file's whole new content. A block that looks like that
 * format but is not complete is refused, because writing it verbatim would put marker lines into
 * the file.</p>
 */
final class FileBlocks {

    /** A file name, then a fenced block holding what the file is to become. */
    private static final Pattern FILE_BLOCK = Pattern.compile(
            "(?:File:\\s*)?([^\\n]+\\.[a-zA-Z0-9]+)\\s*\\n```(?:[a-zA-Z]+)?\\n([\\s\\S]*?)\\n```",
            Pattern.MULTILINE);

    /** Finds the file a block's name stands for, offering near matches when there is none. */
    private final FilePathResolver       resolver;
    /** Puts a file the write rules hold to the person, and decides whether it may be written. */
    private final FileQuestion           files;
    /** The run's session, saved once the files are written so the edit can be undone. */
    private final Supplier<SessionStore> session;
    /** The files the session has seen, which each file written joins. */
    private final ReadBeforeEdit         reads;

    /**
     * @param resolver finds the file a block's name stands for, offering near matches when there
     *                 is none
     * @param files    puts a file the write rules hold to the person, and decides whether it may
     *                 be written
     * @param session  the run's session, saved once the files are written so the edit can be
     *                 undone
     * @param reads    the files the session has seen, which each file written joins
     */
    FileBlocks(FilePathResolver resolver, FileQuestion files, Supplier<SessionStore> session,
               ReadBeforeEdit reads) {
        this.resolver = resolver;
        this.files    = files;
        this.session  = session;
        this.reads    = reads;
    }

    /**
     * Applies every file block in the reply, and says which files it wrote.
     *
     * <p>The names rather than a count, because the auto-commit message is written from this: a
     * commit that says only that something was edited is a commit nobody can read back later, and
     * this is the one place that still knows what was touched.</p>
     *
     * @param reply the model's reply, carrying one fenced block per file
     * @return the files actually written, in the order they were applied
     */
    List<String> applyAll(String reply) {
        Matcher      matcher = FILE_BLOCK.matcher(reply);
        List<String> written = new ArrayList<>();
        while (matcher.find()) {
            String filename = matcher.group(1).trim();
            if (applyOne(filename, matcher.group(2))) {
                written.add(filename);
            }
        }
        if (written.isEmpty()) {
            OutputFormatter.printWarning("No file changes detected in AI response.");
        } else {
            session.get().saveState();
        }
        return written;
    }

    /**
     * Writes one block to the file it names.
     *
     * @param filename the name the block was given
     * @param body     the block's contents
     * @return whether the file was written; the reason it was not has been printed
     */
    private boolean applyOne(String filename, String body) {
        try {
            Optional<Path> target = targetOf(filename);
            if (target.isEmpty()) {
                return false;
            }
            Path             filePath = target.get();
            Optional<String> content  = contentToWrite(filename, body, filePath);
            if (content.isEmpty()) {
                return false;
            }
            write(filePath, content.get());
            OutputFormatter.printSuccess("Applied changes to " + filename);
            return true;
        } catch (IOException e) {
            OutputFormatter.printError("Error applying changes to " + filename + ": " + e.getMessage());
            return false;
        }
    }

    /**
     * The file a block's name stands for, once the person has picked among near matches and the
     * write policy has allowed it.
     *
     * @param filename the name the block was given
     * @return the file to write, or empty when there is none to write
     */
    private Optional<Path> targetOf(String filename) {
        Path                          currentDir = Paths.get(System.getProperty("user.dir"));
        FilePathResolver.ResolvedPath resolved   = resolver.resolveAllowingNew(filename, currentDir);
        Path                          filePath   = resolved.getPath();
        if (!resolved.exists() && resolved.hasAlternatives()) {
            OutputFormatter.printError(resolved.getErrorMessage());
            filePath = resolved.selectFromAlternatives();
            if (filePath == null) {
                return Optional.empty();
            }
        }
        return allowedToWrite(filePath);
    }

    /**
     * Asks the write policy about a file, and says why when it refuses.
     *
     * <p>A gate that fails closed, for one file of the reply: a decision that cannot be reached --
     * the person could not be asked, the grants could not be read -- is logged and refuses that
     * file, and the other blocks are still applied and saved.</p>
     *
     * @param filePath the file about to be written; {@code null} is never allowed
     * @return the same file when it may be written, empty otherwise
     */
    private Optional<Path> allowedToWrite(Path filePath) {
        if (filePath == null) {
            return Optional.empty();
        }
        try {
            WritePathPolicy.Decision decision = files.decideWrite("edit", filePath);
            if (!decision.isAllowed()) {
                OutputFormatter.printError(WritePathPolicy.reasonFor(decision, filePath));
                return Optional.empty();
            }
            return Optional.of(filePath);
        } catch (InvalidPathException e) {
            OutputFormatter.printError("Invalid file path: " + filePath);
            return Optional.empty();
        } catch (RuntimeException e) {
            DebugLogger.getInstance().warn("FileBlocks",
                    "Whether " + filePath + " may be written could not be decided", e);
            OutputFormatter.printError("Not writing " + filePath + ": whether it may be written "
                                       + "could not be decided (" + FailureReason.of(e) + ").");
            return Optional.empty();
        }
    }

    /**
     * What the file is to hold once the block is applied.
     *
     * <p>The edit system prompt asks for {@code SEARCH}/{@code REPLACE} blocks. When their markers
     * are present they are applied against the existing file, because writing them verbatim would
     * put the marker lines into the file and drop every line the block does not contain. Without
     * markers the body is the whole file.</p>
     *
     * @param filename the name the block was given, for the messages
     * @param body     the block's contents
     * @param filePath the file the block is for
     * @return the new content, or empty when the block cannot be applied; the reason is printed
     * @throws IOException if the existing file cannot be read
     */
    private static Optional<String> contentToWrite(String filename, String body, Path filePath)
            throws IOException {
        if (SearchReplaceBlocks.present(body)) {
            return replacedIn(filename, body, filePath);
        }
        if (body.contains("<<<<<<<") || body.contains(">>>>>>>")) {
            // Scaffolding without a complete marker set, such as a block an inner ``` fence cut off
            // before its >>>>>>> terminator. Written verbatim it would overwrite the file with
            // marker text.
            OutputFormatter.printError("Edit response for " + filename + " looks like a "
                    + "truncated/malformed SEARCH/REPLACE block; skipping to avoid corrupting the file.");
            return Optional.empty();
        }
        return Optional.of(body);
    }

    /**
     * Applies a body's {@code SEARCH}/{@code REPLACE} blocks to the file on disk.
     *
     * @param filename the name the block was given, for the messages
     * @param body     the block's contents, known to carry the markers
     * @param filePath the file the block is for; a file that does not exist yet reads as empty
     * @return the new content, or empty when the blocks are malformed or do not match
     * @throws IOException if the existing file cannot be read
     */
    private static Optional<String> replacedIn(String filename, String body, Path filePath)
            throws IOException {
        List<String[]> blocks = SearchReplaceBlocks.parse(body);
        if (blocks.isEmpty()) {
            OutputFormatter.printError("Malformed SEARCH/REPLACE block for " + filename
                    + "; skipping to avoid corrupting the file.");
            return Optional.empty();
        }
        String existing = Files.exists(filePath)
                ? Files.readString(filePath, StandardCharsets.UTF_8)
                : "";
        StringBuilder applyError = new StringBuilder();
        String        replaced   = SearchReplaceBlocks.applyTo(existing, blocks, applyError);
        if (replaced == null) {
            OutputFormatter.printError("Could not apply the edit to " + filename
                    + ", so the file is unchanged. " + applyError);
            return Optional.empty();
        }
        return Optional.of(replaced);
    }

    /**
     * Writes the file through a staging file, so a failure part-way leaves the original whole.
     *
     * <p>No {@code .backup} sibling is kept: undo works through git, which already holds what the
     * file said, while the copies were untracked litter that a hard reset left in place and the
     * auto-commit's {@code git add .} would commit as source.</p>
     *
     * @param filePath the file to write
     * @param content  what it is to hold
     * @throws IOException if the directory or the file cannot be written
     */
    private void write(Path filePath, String content) throws IOException {
        Path parent = filePath.getParent();
        if (parent != null && !Files.exists(parent)) {
            Files.createDirectories(parent);
        }
        AtomicFileWrite.writeString(filePath, content);
        // Having written it, the run knows what is in it; see ReadBeforeEdit.
        reads.sawContents(filePath);
    }
}
