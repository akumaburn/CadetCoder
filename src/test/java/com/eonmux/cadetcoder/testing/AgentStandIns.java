package com.eonmux.cadetcoder.testing;

import com.eonmux.cadetcoder.ai.CompletionService;
import com.eonmux.cadetcoder.ai.ModelAccess;
import com.eonmux.cadetcoder.commands.ConversationSettings;
import com.eonmux.cadetcoder.commands.HarnessSettings;
import com.eonmux.cadetcoder.context.ContextEngine;
import com.eonmux.cadetcoder.context.ProjectKnowledge;

/**
 * The settings an agent run is held to, with a stand-in where a test needs one: the model that
 * answers the run's requests, or the project index its prompts are searched from.
 *
 * <p>The agent reads both from its settings, so a test changes the settings rather than the
 * agent.</p>
 */
public final class AgentStandIns {

    private AgentStandIns() {
    }

    /**
     * The same settings, with every request to the model put to {@code completions}.
     *
     * @param settings    the settings to start from
     * @param completions what answers the run's requests
     * @return the settings
     */
    public static HarnessSettings answeredBy(HarnessSettings settings, CompletionService completions) {
        ConversationSettings conversation = settings.conversation();
        ModelAccess          model        = conversation.model();
        ModelAccess          standIn      = new ModelAccess(model.ai(), completions, model.prompts(),
                                                            model.budget());
        return new HarnessSettings(new ConversationSettings(standIn, conversation.compaction(),
                                                            conversation.permissions(),
                                                            conversation.session(),
                                                            conversation.clock(),
                                                            conversation.ticker()),
                                   settings.world(), settings.baseDir(), settings.project());
    }

    /**
     * The same settings, with the project's prompts searched from {@code index}.
     *
     * @param settings the settings to start from
     * @param index    the index the run's prompts are searched from
     * @return the settings
     */
    public static HarnessSettings searching(HarnessSettings settings, ContextEngine index) {
        ProjectKnowledge project = settings.project();
        return new HarnessSettings(settings.conversation(), settings.world(), settings.baseDir(),
                                   new ProjectKnowledge(project.context(), project.repository(),
                                                        () -> index));
    }
}
