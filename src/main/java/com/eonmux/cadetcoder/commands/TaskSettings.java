package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.ModelAccess;
import com.eonmux.cadetcoder.context.FilePathResolver;
import com.eonmux.cadetcoder.error.FailureReporter;
import com.eonmux.cadetcoder.security.Safeguards;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;

import java.util.Objects;

/**
 * What a command that asks the model about a project file works with: the conversation it holds
 * with the model, the safety policy the file is put to, what a search for the file skips, and where
 * a failure it cannot handle is reported.
 *
 * <p>Immutable; the parts are as thread-safe as they say.</p>
 *
 * @param conversation the model settings and the permission modes the conversation runs under
 * @param safeguards   the run's safety policy
 * @param treeWalk     what a search of the project skips
 * @param failures     the reporter of failures the command cannot handle itself
 */
public record TaskSettings(ConversationSettings conversation, Safeguards safeguards,
                           ProjectTreeWalk treeWalk, FailureReporter failures) {

    /** Refuses a missing part, which the command would otherwise find only while it runs. */
    public TaskSettings {
        Objects.requireNonNull(conversation, "conversation");
        Objects.requireNonNull(safeguards, "safeguards");
        Objects.requireNonNull(treeWalk, "treeWalk");
        Objects.requireNonNull(failures, "failures");
    }

    /** @return the model: its settings, the service requests are put through and the templates */
    public ModelAccess model() {
        return conversation.model();
    }

    /** @return a resolver that finds a file of a similar name, skipping what {@link #treeWalk} skips */
    public FilePathResolver resolver() {
        return new FilePathResolver(treeWalk);
    }
}
