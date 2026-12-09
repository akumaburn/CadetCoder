package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.config.CompactionConfig;
import com.eonmux.cadetcoder.context.ProjectKnowledge;
import com.eonmux.cadetcoder.jobs.BackgroundWork;

import java.nio.file.Path;
import java.util.Objects;

/**
 * The settings an agent run is held to: those of its conversation with the model, what its world
 * allows, and what its prompts tell the model about the project.
 *
 * <p>Immutable as a holder; the sections it holds are the run's own.</p>
 *
 * @param conversation the model the run reasons with, and when its transcript is folded
 * @param world        what the run's world is held to: the commands it may run, what of the
 *                     workspace it observes, and how many workers run at once
 * @param baseDir      the base directory, which holds the credential of a model a stalled run
 *                     escalates to
 * @param project      what the run's prompts tell the model about the project: where its
 *                     repository stands, and what its search index finds for the task
 */
public record HarnessSettings(ConversationSettings conversation, ActionRules world, Path baseDir,
                              ProjectKnowledge project) {

    /**
     * Refuses a missing part, which a run would otherwise fail on only once it reached it.
     *
     * @param conversation the settings of the conversation with the model
     * @param world        what the run's world is held to
     * @param baseDir      the base directory
     * @param project      what the run's prompts tell the model about the project
     */
    public HarnessSettings {
        Objects.requireNonNull(conversation, "conversation");
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(baseDir, "baseDir");
        Objects.requireNonNull(project, "project");
    }

    /** @return the AI settings: the model, its window, and the one a stalled run escalates to */
    public AiConfig ai() {
        return conversation.ai();
    }

    /** @return the compaction settings, which set the size a transcript is folded at */
    public CompactionConfig compaction() {
        return conversation.compaction();
    }

    /** @return the session's timers, jobs and workers, which the run's prompts are told about */
    public BackgroundWork background() {
        return conversation.session().background();
    }
}
