package com.eonmux.cadetcoder.ai.templates;

import java.util.ArrayList;
import java.util.List;

/**
 * What every chat template shares: its registry name, its description, and the single-turn form,
 * which is a conversation of one user message and no system prompt.
 *
 * <p>A subclass supplies {@link #formatConversation}; the way it lays out each message is its own
 * business, because no two model families agree on it.</p>
 */
public abstract class AbstractChatTemplate implements ChatTemplate {
    private final String name;
    private final String description;

    protected AbstractChatTemplate(String name, String description) {
        this.name        = name;
        this.description = description;
    }

    @Override
    public String getName() {
        return name;
    }

    @Override
    public String getDescription() {
        return description;
    }

    @Override
    public String formatSingleTurn(String input) {
        List<Message> messages = new ArrayList<>();
        messages.add(new Message("user", input));
        return formatConversation("", messages);
    }

    /**
     * Appends a line and the newline that ends it.
     *
     * @param prompt the prompt being built
     * @param line   the line's text
     */
    protected static void appendLine(StringBuilder prompt, String line) {
        prompt.append(line).append("\n");
    }

    /**
     * Appends text with no line break after it.
     *
     * @param prompt the prompt being built
     * @param text   the text to append
     */
    protected static void append(StringBuilder prompt, String text) {
        prompt.append(text);
    }
}
