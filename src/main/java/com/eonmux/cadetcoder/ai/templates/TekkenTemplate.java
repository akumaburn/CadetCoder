package com.eonmux.cadetcoder.ai.templates;

import java.util.List;

/**
 * Tekken (Mistral V7) template implementation.
 * Format: <s>[SYSTEM_PROMPT]system[/SYSTEM_PROMPT][INST]user[/INST]assistant</s>
 */
public final class TekkenTemplate extends AbstractChatTemplate {

    public TekkenTemplate() {
        super("tekken", "Mistral V7 Tekken format");
    }

    @Override
    public String formatConversation(String systemPrompt, List<Message> messages) {
        StringBuilder prompt = new StringBuilder();
        append(prompt, "<s>");
        if (systemPrompt != null && !systemPrompt.isEmpty()) {
            appendLine(prompt, "[SYSTEM_PROMPT]");
            appendLine(prompt, systemPrompt);
            appendLine(prompt, "[/SYSTEM_PROMPT]");
        }

        for (Message message : messages) {
            formatMessage(prompt, message);
        }

        return prompt.toString();
    }

    private static void formatMessage(StringBuilder dialogue, Message message) {
        String role    = message.getRole();
        String content = message.getContent();

        if ("user".equals(role)) {
            append(dialogue, "[INST]");
            append(dialogue, content);
            append(dialogue, "[/INST]");
        } else if ("assistant".equals(role)) {
            append(dialogue, content);
            append(dialogue, "</s>");
        }
    }
}