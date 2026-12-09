package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.config.ContextConfig;
import com.eonmux.cadetcoder.context.ProjectKnowledge;

import java.util.Objects;

/**
 * The settings a prompt is built under: the model's, which bound its size and name its chat
 * template; how much of each file it may show; and what it tells the model about the project.
 *
 * <p>Immutable as a holder; the sections it holds are the run's own.</p>
 *
 * @param model   the model: its settings, which name its chat template, the prompt templates and
 *                the budget a prompt is held to
 * @param context the context settings: how many lines of a file a prompt shows
 * @param project what a prompt can tell the model about the project
 */
public record PromptSettings(ModelAccess model, ContextConfig context,
                             ProjectKnowledge project) {

    /**
     * Refuses a missing section, which every prompt would otherwise fail on when it is measured.
     *
     * @param model   the model
     * @param context the context settings
     * @param project what a prompt can tell the model about the project
     */
    public PromptSettings {
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(project, "project");
    }

    /** @return the AI settings: the model, its windows and its chat template */
    public AiConfig ai() {
        return model.ai();
    }

    /** @return {@code context.maxLinesPerFile}: the lines of a file a prompt shows */
    public int linesPerFile() {
        return context.getMaxLinesPerFile();
    }
}
