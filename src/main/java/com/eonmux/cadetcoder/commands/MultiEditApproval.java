package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.ui.InteractivePrompts;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.AtomicFileWrite;
import com.eonmux.cadetcoder.util.UnifiedDiff;
import org.eclipse.jgit.api.errors.GitAPIException;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The steps of {@code multiedit} that follow the draft: the question whether to apply the edits,
 * and writing them, all or nothing, once they are approved.
 *
 * <p>Not thread-safe: it belongs to one {@link MultiEditCommand} and runs on the thread driving
 * that command's run.</p>
 */
final class MultiEditApproval {

    private final MultiEditCommand owner;
    /** The files the session has seen, which the file written joins. */
    private final ReadBeforeEdit   reads;

    /**
     * @param owner the command whose steps these are, which takes the next step
     * @param reads the files the session has seen, which the file written joins
     */
    MultiEditApproval(MultiEditCommand owner, ReadBeforeEdit reads) {
        this.owner = owner;
        this.reads = reads;
    }

    /** What the draft left in the run's context for the write. */
    private record Draft(Path path, String original, String working,
                         List<EditOperation> operations) {
    }

    /**
     * The {@code preview_edits} step: reads the answer to whether to apply the edits.
     *
     * @param context     the run's context, holding the arguments
     * @param llmResponse the answer; in auto mode the question went to the model and this is its
     *                    answer
     * @return the next step's result
     */
    StepResult readConsent(Map<String, Object> context, String llmResponse) {
        if (!InteractivePrompts.isOn() && !owner.standIn().answersNow()) {
            SkippedConsent.announce();
            return owner.continueAt("apply_edits", (String[]) context.get("args"), context);
        }
        switch (ChangeConsent.readFrom(llmResponse)) {
            case CANCEL:
                // Declined, not failed: the files are untouched because the user said so.
                return StepResult.interrupted(owner.standIn().answersNow()
                        ? "Edits declined; who answered no, and why, is shown above"
                        : "Edits cancelled by user", context);
            case MODIFY:
                context.put("step", "modify_edits");
                return StepResult.continuing("Let's modify the edits", context,
                        "What would you like to change about the edits?").addressedToUser();
            case APPLY:
                return owner.continueAt("apply_edits", (String[]) context.get("args"), context);
            default:
                return StepResult.continuing("Please confirm", context,
                        "Please respond with 'yes' to apply, 'no' to cancel, or 'modify' to change the edits.")
                        .addressedToUser();
        }
    }

    /**
     * The {@code apply_edits} step: makes every edit, then writes the file once, or writes nothing
     * when any edit fails.
     *
     * @param context the run's context, holding the draft
     * @return whether the edits were written
     */
    StepResult apply(Map<String, Object> context) {
        if (owner.settings().safeguards().readOnly().isEnabled()) {
            owner.settings().safeguards().readOnly().refuse("edit file");
            return StepResult.failure("Read-only mode is enabled", context);
        }
        Optional<Draft> draft = draftIn(context);
        if (draft.isEmpty()) {
            return StepResult.success("Edits completed successfully", context);
        }
        try {
            return written(draft.get(), context);
        } catch (IOException | GitAPIException e) {
            return StepResult.failure("Error applying edits: " + e.getMessage(), context);
        }
    }

    private static Optional<Draft> draftIn(Map<String, Object> context) {
        if (context.get("operations") instanceof List<?> operations
            && context.get("workingContent") instanceof String working
            && context.get("originalContent") instanceof String original
            && context.get("path") instanceof Path path) {
            return Optional.of(new Draft(path, original, working, operationsIn(operations)));
        }
        return Optional.empty();
    }

    private static List<EditOperation> operationsIn(List<?> held) {
        List<EditOperation> operations = new ArrayList<>();
        for (Object element : held) {
            if (element instanceof EditOperation operation) {
                operations.add(operation);
            }
        }
        return operations;
    }

    /**
     * Makes the edits and writes the result, unless an edit fails or the file moved on.
     *
     * @throws IOException     if the file cannot be written
     * @throws GitAPIException if the auto-commit fails
     */
    private StepResult written(Draft draft, Map<String, Object> context)
            throws IOException, GitAPIException {
        OutputFormatter.printHeader("Applying " + draft.operations().size() + " edit operations");
        String working;
        try {
            working = editsMadeTo(draft);
        } catch (IllegalArgumentException failed) {
            return rolledBack(failed.getMessage(), context);
        }
        if (draft.original().equals(working)) {
            return StepResult.failure(
                    "Error: No changes were made to the file. No matches found.", context);
        }
        // The file was read before the confirmation this step answers. Anything written to it
        // while that was being asked is not in the edited text, and writing it would erase it.
        String movedOn = UnchangedSince.reasonNotToWrite(draft.path(), draft.original());
        if (movedOn != null) {
            OutputFormatter.printError(movedOn);
            return StepResult.failure(movedOn, context);
        }
        writeAndReport(draft, working);
        owner.autoCommit().recordIfEnabled("Applied " + draft.operations().size()
                                           + " edit operations to " + draft.path().getFileName());
        return StepResult.success("Edits completed successfully", context);
    }

    /**
     * Reports an edit that failed, and that nothing was written because of it.
     *
     * <p>The reason travels into the step's failure as well as onto the console: the step copy is
     * what the run loop puts in front of a model as "Error:".</p>
     *
     * @param why     which edit failed, and why
     * @param context the run's context
     * @return the failure
     */
    private static StepResult rolledBack(String why, Map<String, Object> context) {
        OutputFormatter.printError(why);
        return StepResult.failure("Error: Rolling back all changes - no edits applied. " + why, context);
    }

    /**
     * Makes every edit, in order, on the drafted text.
     *
     * <p>Nothing is written here, and a later edit that fails rolls the whole batch back, so an edit
     * that matched is reported as matched and not as applied.</p>
     *
     * @param draft the draft
     * @return the edited text
     * @throws IllegalArgumentException naming the edit that failed and why
     */
    private static String editsMadeTo(Draft draft) {
        String working = draft.working();
        for (int i = 0; i < draft.operations().size(); i++) {
            EditOperation op         = draft.operations().get(i);
            String        beforeEdit = working;
            try {
                working = op.applyTo(working);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Edit " + (i + 1) + " failed: " + e.getMessage(), e);
            }
            if (beforeEdit.equals(working)) {
                OutputFormatter.printWarning("Edit " + (i + 1) + ": No matches found for: " + op.oldString());
            } else {
                OutputFormatter.printInfo("Edit " + (i + 1) + ": matched");
            }
        }
        return working;
    }

    /**
     * Saves the session for undo and writes the file through a staging file, so the original is
     * untouched until the move and no {@code .backup} sibling is left behind.
     */
    private void writeAndReport(Draft draft, String working) throws IOException {
        owner.settings().conversation().session().store().saveState();
        AtomicFileWrite.writeString(draft.path(), working);
        // Having written it, the run knows what is in it; see ReadBeforeEdit.
        reads.sawContents(draft.path());
        OutputFormatter.printSuccess("All edits applied successfully to " + draft.path().getFileName());

        UnifiedDiff.Tally tally = UnifiedDiff.tally(draft.original(), working);
        OutputFormatter.printInfo("Lines changed: " + tally.added() + " added, "
                                  + tally.removed() + " removed");
    }
}
