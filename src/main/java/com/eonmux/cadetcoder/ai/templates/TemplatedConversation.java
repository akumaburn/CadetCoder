package com.eonmux.cadetcoder.ai.templates;

import org.magicwerk.brownies.collections.GapList;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A system half and the turns after it, formatted in one of the {@link LegacyTemplate legacy
 * templates}.
 *
 * <p>Not thread-safe: it is filled in and read by the builder that holds it.</p>
 */
public final class TemplatedConversation {

    private final List<String> userTurns      = new GapList<>();
    private final List<String> assistantTurns = new GapList<>();
    private       String       context;
    private       LegacyTemplate template;

    /** @param template the template to format with */
    public TemplatedConversation(LegacyTemplate template) {
        this.template = template;
    }

    /** @return the system half, or {@code null} when none was given */
    public String context() {
        return context;
    }

    /** @param context the system half */
    public void setContext(String context) {
        this.context = context;
    }

    /** @return the template the turns are formatted with */
    public LegacyTemplate template() {
        return template;
    }

    /** @param template the template to format with */
    public void setTemplate(LegacyTemplate template) {
        this.template = template;
    }

    /** @param message a user turn, in the order the turns were taken */
    public void addUserTurn(String message) {
        userTurns.add(message);
    }

    /** @param message an assistant turn, in the order the turns were taken */
    public void addAssistantTurn(String message) {
        assistantTurns.add(message);
    }

    /**
     * @param input the input
     * @return the input framed the way the template frames a user turn that the model answers next
     */
    public String prepareInput(String input) {
        return template.frameInput(input);
    }

    /** @return the system half and every turn, formatted */
    public String build() {
        if (template == LegacyTemplate.LLAMA3) {
            // The one template with no format of its own here. Llama 3's format lives in the chat
            // templates, which are the live implementation of every template, so this renders
            // through that one rather than growing a second copy that can drift.
            return renderAsLlama3();
        }
        return template.frameSystem(context) + interleavedTurns();
    }

    private String renderAsLlama3() {
        List<ChatTemplate.Message> messages = new ArrayList<>();
        for (String turn : userTurns) {
            messages.add(new ChatTemplate.Message("user", turn));
        }
        return new Llama3Template().formatConversation(context, messages);
    }

    /** The turns, a user turn and then an assistant turn, for as long as either has any left. */
    private String interleavedTurns() {
        StringBuilder turns = new StringBuilder();
        int           count = Math.max(userTurns.size(), assistantTurns.size());
        for (int turn = 0; turn < count; turn++) {
            if (turn < userTurns.size()) {
                turns.append(template.frameUser(userTurns.get(turn)));
            }
            if (turn < assistantTurns.size()) {
                turns.append(template.frameAssistant(assistantTurns.get(turn)));
            }
        }
        return turns.toString();
    }

    @Override
    public int hashCode() {
        return Objects.hash(context, userTurns, assistantTurns, template);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof TemplatedConversation that)) {
            return false;
        }
        return Objects.equals(context, that.context)
               && Objects.equals(userTurns, that.userTurns)
               && Objects.equals(assistantTurns, that.assistantTurns)
               && template == that.template;
    }
}
