package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.net.LLMException;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.UnifiedDiff;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The steps of {@code multiedit} that draft its edits: taking the request, reading it into edit
 * operations, and trying them on a copy of the file so the approval is asked about a change known
 * to apply.
 *
 * <p>Not thread-safe: it belongs to one {@link MultiEditCommand} and runs on the thread driving
 * that command's run.</p>
 */
final class MultiEditDrafting {

    private final MultiEditCommand owner;
    /** The files the session has seen, which the file edited must be among. */
    private final ReadBeforeEdit   reads;

    /**
     * @param owner the command whose steps these are, which reads the request and takes the next
     *              step
     * @param reads the files the session has seen, which the file edited must be among
     */
    MultiEditDrafting(MultiEditCommand owner, ReadBeforeEdit reads) {
        this.owner = owner;
        this.reads = reads;
    }

    /**
     * The {@code get_edit_request} step: takes the edits asked for in answer.
     *
     * @param context     the run's context, holding the arguments
     * @param llmResponse the answer to what edits to make
     * @return the next step's result
     */
    StepResult takeAskedRequest(Map<String, Object> context, String llmResponse) {
        if (llmResponse == null || llmResponse.trim().isEmpty()) {
            return StepResult.failure("No edit request provided, multiedit cancelled", context);
        }
        String[] originalArgs = (String[]) context.get("args");
        String[] newArgs      = new String[] {originalArgs[0], llmResponse.trim()};
        context.put("args", newArgs);
        return owner.continueAt("prepare_edits", newArgs, context);
    }

    /**
     * The {@code modify_edits} step: adds the change asked for to the request and drafts again.
     *
     * @param context     the run's context, holding the arguments
     * @param llmResponse what to change about the edits
     * @return the next step's result
     */
    StepResult modifyRequest(Map<String, Object> context, String llmResponse) {
        if (llmResponse == null || llmResponse.trim().isEmpty()) {
            return StepResult.failure("No modifications provided, multiedit cancelled", context);
        }
        String[] originalArgs    = (String[]) context.get("args");
        String   originalRequest = String.join(" ", Arrays.copyOfRange(originalArgs, 1, originalArgs.length));
        String[] newArgs         =
                new String[] {originalArgs[0], originalRequest + " (Modified: " + llmResponse + ")"};
        context.put("args", newArgs);
        return owner.continueAt("prepare_edits", newArgs, context);
    }

    /**
     * The {@code prepare_edits} step: reads the file and the request, and shows the whole change
     * for approval.
     *
     * @param context the run's context, holding the file and the arguments
     * @return the question whether to apply the edits, or why there are none
     */
    StepResult prepare(Map<String, Object> context) {
        String   filePathStr = context.get("filePath") instanceof String held ? held : null;
        String[] currentArgs = context.get("args") instanceof String[] held ? held : null;
        if (filePathStr == null || currentArgs == null || currentArgs.length < 1) {
            return StepResult.failure(
                    "Error: Internal state missing file path or edit arguments", context);
        }
        Optional<Path> path = MultiEditFileChoice.writable(Paths.get(filePathStr), owner.files());
        if (path.isEmpty()) {
            return StepResult.failure("Error: Access denied for file path: " + filePathStr, context);
        }
        // A model that has not read the file writes the text to search for from memory, so the
        // search misses and the turn is spent on an edit that changed nothing. Refused before
        // anything is computed or confirmed; see ReadBeforeEdit.
        String unread = reads.reasonNotToChange(path.get(), "multiedit");
        if (unread != null) {
            OutputFormatter.printError(unread);
            return StepResult.failure(unread, context);
        }
        try {
            return draftedFor(path.get(), currentArgs, context);
        } catch (IOException | LLMException | IllegalStateException e) {
            return StepResult.failure("Error preparing edits: " + e.getMessage(), context);
        }
    }

    /**
     * Reads the file and the request's operations, and tries them.
     *
     * @param path        the file, allowed to be written and read before
     * @param currentArgs the arguments, the file first and the request after it
     * @param context     the run's context
     * @return the question whether to apply the edits, or why there are none
     * @throws IOException if the file cannot be read
     */
    private StepResult draftedFor(Path path, String[] currentArgs, Map<String, Object> context)
            throws IOException {
        String originalContent = Files.readString(path, StandardCharsets.UTF_8);
        context.put("originalContent", originalContent);
        context.put("path", path);

        String[] requestParts = Arrays.copyOfRange(currentArgs, 1, currentArgs.length);
        Optional<List<EditOperation>> operations =
                owner.operationsFor(path, originalContent, requestParts);
        if (operations.isEmpty()) {
            return StepResult.failure(MultiEditCommand.malformedRequest(currentArgs[0]), context);
        }
        if (operations.get().isEmpty()) {
            // No operations is an error, so the run does not read a no-op as completion.
            return StepResult.failure(
                    "Error: No edit operations could be determined from your request", context);
        }
        return tried(path, originalContent, operations.get(), context);
    }

    /**
     * Tries the edits on a copy and shows the change they make.
     *
     * <p>Tried before anything is asked. An edit whose OLD: text is not in the file was shown for
     * approval, approved, and only then found to miss, so the answer -- the user's, or the model's
     * in auto mode -- was asked for nothing.</p>
     */
    private static StepResult tried(Path path, String originalContent,
                                    List<EditOperation> operations, Map<String, Object> context) {
        String edited;
        try {
            edited = appliedToCopy(originalContent, operations);
        } catch (IllegalArgumentException misses) {
            return StepResult.failure("Error: No edits were applied. " + misses.getMessage(), context);
        }
        context.put("operations", operations);
        context.put("workingContent", originalContent);
        context.put("step", "preview_edits");

        // The whole change, as a diff of the file before and after: an approval given on part of
        // it was given on something nobody could see.
        String name    = path.getFileName().toString();
        String preview = "I will apply " + operations.size() + " edit operation"
                         + (operations.size() == 1 ? "" : "s") + " to " + path + ":\n\n"
                         + UnifiedDiff.between(new UnifiedDiff.Side("a/" + name, originalContent),
                                               new UnifiedDiff.Side("b/" + name, edited),
                                               UnifiedDiff.DEFAULT_CONTEXT);
        return StepResult.continuing(preview, context,
                "Do you want to apply these edits? (yes/no/modify)")
                .addressedToUser();
    }

    /**
     * Applies the edits to a copy of the file's text.
     *
     * @param content    the file's text
     * @param operations the edits, in order
     * @return the text with every edit applied
     * @throws IllegalArgumentException saying which edit cannot be applied and why, or that the
     *                                  edits change nothing
     */
    private static String appliedToCopy(String content, List<EditOperation> operations) {
        String working = content;
        for (int i = 0; i < operations.size(); i++) {
            try {
                working = operations.get(i).applyTo(working);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Edit " + (i + 1) + " failed: " + e.getMessage(), e);
            }
        }
        if (working.equals(content)) {
            throw new IllegalArgumentException("The edits change nothing in the file.");
        }
        return working;
    }
}
