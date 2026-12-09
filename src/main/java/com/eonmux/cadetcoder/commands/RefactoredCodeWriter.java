package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.security.WritePathPolicy;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Writes the refactored code from a model's reply to the one file being refactored.
 *
 * <p>Refactoring is restricted to the single originally resolved target file (the path validated
 * when the file was read). The model controls both the declared header path and the block
 * contents, so any header that does not resolve to the target file is rejected to prevent a crafted
 * reply from writing to an arbitrary location. Headerless blocks default to the target. Immutable.</p>
 */
final class RefactoredCodeWriter {

    private static final String FENCE = "```";

    private final String       targetPath;
    /** Puts a target the write rules hold to the person, and decides whether it may be written. */
    private final FileQuestion files;

    /**
     * A fenced block of the reply.
     *
     * @param header  the file path named on the line before the block, or {@code null}
     * @param content the lines inside the fences, each ended by a newline
     * @param closed  whether the reply closed the block
     */
    record CodeBlock(String header, String content, boolean closed) {
    }

    /**
     * @param targetPath the originally resolved file being refactored
     * @param files      puts a target the write rules hold to the person, and decides whether it
     *                   may be written
     * @throws NullPointerException if {@code targetPath} is null
     */
    RefactoredCodeWriter(String targetPath, FileQuestion files) {
        this.targetPath = Objects.requireNonNull(targetPath, "targetPath");
        this.files      = Objects.requireNonNull(files, "files");
    }

    /**
     * Writes the first non-empty block meant for the target file, and warns about every block
     * meant for another file and about a block the reply left open.
     *
     * @param aiResponse the raw model reply containing fenced code blocks
     * @return the number of files written (0 or 1)
     */
    int writeFrom(String aiResponse) {
        boolean written = false;
        for (CodeBlock block : blocksIn(aiResponse)) {
            if (!block.closed()) {
                warnIncomplete(block);
            } else if (block.header() != null && !samePath(block.header(), targetPath)) {
                OutputFormatter.printWarning(
                        "Skipping refactoring block for unexpected file '" + block.header() +
                        "'; only '" + targetPath + "' may be modified by this command");
            } else if (!block.content().isEmpty() && !written) {
                written = writeTarget(block.content());
            }
        }
        return written ? 1 : 0;
    }

    private void warnIncomplete(CodeBlock block) {
        if (block.content().isEmpty()) {
            return;
        }
        OutputFormatter.printWarning("Incomplete code block in AI response: file " +
                                     (block.header() != null ? block.header() : targetPath) +
                                     " was not fully defined");
    }

    /**
     * Splits a reply into its fenced blocks, in order. A line outside a block that looks like a file
     * path becomes the header of the next block; a block the reply never closes comes last, marked
     * as not closed.
     *
     * @param reply the model's reply
     * @return the blocks, possibly none
     */
    static List<CodeBlock> blocksIn(String reply) {
        List<CodeBlock> blocks  = new ArrayList<>();
        String          header  = null;
        StringBuilder   content = null;
        for (String line : reply.split("\\r?\\n")) {
            boolean fence = line.trim().startsWith(FENCE);
            if (content == null) {
                if (fence) {
                    content = new StringBuilder();
                } else if (looksLikeFilePath(line)) {
                    header = line.trim();
                }
            } else if (fence) {
                blocks.add(new CodeBlock(header, content.toString(), true));
                header  = null;
                content = null;
            } else {
                content.append(line).append("\n");
            }
        }
        if (content != null) {
            blocks.add(new CodeBlock(header, content.toString(), false));
        }
        return blocks;
    }

    /**
     * Writes refactored content to the target file after enforcing the shared write policy.
     *
     * <p>The path is re-checked here rather than trusted from earlier in the turn: the model
     * controls both the contents and the file name in a refactor, and the name it produced is not
     * necessarily the one the user asked about. {@link WritePathPolicy} is the same rule
     * {@code write}, {@code edit}, {@code multiedit} and {@code notebookedit} apply, so containment
     * holds whatever {@code security.allowOutsideProject} is set to.</p>
     *
     * @return true if the file was written, false if rejected or the write failed
     */
    private boolean writeTarget(String content) {
        Path target = Paths.get(targetPath);
        WritePathPolicy.Decision decision = files.decideWrite("refactor", target);
        if (!decision.isAllowed()) {
            OutputFormatter.printError("Refactoring target rejected: "
                                       + WritePathPolicy.reasonFor(decision, target));
            return false;
        }
        try {
            Files.write(target, content.getBytes(StandardCharsets.UTF_8));
            OutputFormatter.printSuccess("Applied refactoring to " + targetPath);
            return true;
        } catch (IOException e) {
            OutputFormatter.printError("Error applying refactoring to " + targetPath + ": " + e.getMessage());
            return false;
        }
    }

    /**
     * Whether two path strings resolve to the same file. Both are normalized to absolute form so a
     * header expressed differently (relative form, redundant separators) still matches the
     * originally resolved target. A string that is not a path names no file.
     */
    static boolean samePath(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        if (a.equals(b)) {
            return true;
        }
        try {
            return Paths.get(a).toAbsolutePath().normalize()
                    .equals(Paths.get(b).toAbsolutePath().normalize());
        } catch (InvalidPathException notAPath) {
            return false;
        }
    }

    /**
     * Recognizes a line that names a target file/path for any extension (not just .java).
     * A header line is a single, non-blank token that is not a code fence and either carries
     * a dotted extension or contains a path separator.
     */
    static boolean looksLikeFilePath(String line) {
        String trimmed = line.trim();
        if (trimmed.isEmpty() || trimmed.startsWith(FENCE) || trimmed.contains(" ")) {
            return false;
        }
        int lastSlash = Math.max(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'));
        String name   = lastSlash >= 0 ? trimmed.substring(lastSlash + 1) : trimmed;
        int dot = name.lastIndexOf('.');
        boolean hasExtension = dot > 0 && dot < name.length() - 1;
        return hasExtension || lastSlash >= 0;
    }
}
