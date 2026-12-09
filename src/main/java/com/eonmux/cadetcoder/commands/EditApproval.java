package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.ui.InteractivePrompts;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import org.eclipse.jgit.api.errors.GitAPIException;

import java.util.List;
import java.util.Map;

/**
 * The steps of {@code edit} that follow the draft: the question whether to apply it, and writing
 * it once it is approved.
 *
 * <p>Not thread-safe: it belongs to one {@link EditCommand} and runs on the thread driving that
 * command's run.</p>
 */
final class EditApproval {

    private final EditCommand    owner;
    /** The files the session has seen, which each file written joins. */
    private final ReadBeforeEdit reads;

    /**
     * @param owner the command whose steps these are, which takes the next step
     * @param reads the files the session has seen, which each file written joins
     */
    EditApproval(EditCommand owner, ReadBeforeEdit reads) {
        this.owner = owner;
        this.reads = reads;
    }

    /**
     * The {@code preview_changes} step: reads the answer to whether to apply the drafted change.
     *
     * @param args        the command's arguments
     * @param context     the run's context
     * @param llmResponse the answer; in auto mode the question went to the model and this is its
     *                    answer
     * @return the next step's result
     */
    StepResult readConsent(String[] args, Map<String, Object> context, String llmResponse) {
        if (!InteractivePrompts.isOn() && !owner.standIn().answersNow()) {
            SkippedConsent.announce();
            return owner.continueAt("apply_changes", args, context);
        }
        switch (ChangeConsent.readFrom(llmResponse)) {
            case CANCEL:
                // Declined, not failed: the file is untouched because the user said so.
                return StepResult.interrupted(owner.standIn().answersNow()
                        ? "Edit declined; who answered no, and why, is shown above"
                        : "Edit cancelled by user", context);
            case MODIFY:
                context.put("step", "modify_edit");
                return StepResult.continuing("Let's modify the edit", context,
                        "What would you like to change about the proposed edits?").addressedToUser();
            case APPLY:
                return owner.continueAt("apply_changes", args, context);
            default:
                return StepResult.continuing("Please confirm", context,
                        "Please respond with 'yes' to apply, 'no' to cancel, or 'modify' to change the edits.")
                        .addressedToUser();
        }
    }

    /**
     * The {@code apply_changes} step: writes the approved change, and commits it when auto-commit
     * is on.
     *
     * @param context the run's context, holding the model's reply
     * @return whether the change was written
     */
    StepResult apply(Map<String, Object> context) {
        if (owner.settings().safeguards().readOnly().isEnabled()) {
            owner.settings().safeguards().readOnly().refuse("edit file");
            return StepResult.failure("Read-only mode is enabled", context);
        }
        String aiResponse = (String) context.get("aiResponse");
        if (aiResponse == null) {
            OutputFormatter.printWarning("No AI response received; skipping apply.");
            return StepResult.success("Edit skipped: no AI response received", context);
        }
        if (!aiResponse.contains("```")) {
            // Plain prose, not a structured patch: written verbatim it would destroy the target
            // file's content.
            OutputFormatter.printWarning(
                    "AI response contained no fenced code block; skipping edit to avoid " +
                    "overwriting files with prose.");
            return StepResult.failure(
                    "Edit skipped: AI response had no fenced code block to apply", context);
        }
        TaskSettings settings = owner.settings();
        FileBlocks   blocks   = new FileBlocks(settings.resolver(),
                                               new FileQuestion(settings.safeguards()),
                                               settings.conversation().session().sessions(),
                                               reads);
        return written(blocks.applyAll(aiResponse), context);
    }

    /**
     * Reports the files written, and commits them when auto-commit is on.
     *
     * @param changedFiles the files the reply's blocks were written to
     * @param context      the run's context
     * @return a failure when nothing was written, since the exit code must say no edit was made
     */
    private StepResult written(List<String> changedFiles, Map<String, Object> context) {
        if (changedFiles.isEmpty()) {
            OutputFormatter.printError("No changes were applied.");
            return StepResult.failure("Edit failed: no changes were applied", context);
        }
        OutputFormatter.printSuccess("Changes applied successfully.");
        try {
            owner.autoCommit().recordIfEnabled(EditCommand.changeSummaryOf(changedFiles));
        } catch (GitAPIException e) {
            return StepResult.failure("Failed to apply changes: " + e.getMessage(), context);
        }
        return StepResult.success("Edit completed successfully", context);
    }
}
