package com.eonmux.cadetcoder.ai.templates;

import java.util.List;

/**
 * Deepseek template implementation.
 * Format: <|User|>user message<|Assistant|>assistant response<|end_of_sentence|>
 */
public final class DeepseekTemplate extends AbstractChatTemplate {

    public DeepseekTemplate() {
        super("deepseek", "Deepseek model chat format");
    }

    @Override
    public String formatConversation(String systemPrompt, List<Message> messages) {
        StringBuilder prompt = new StringBuilder();
        if (systemPrompt != null && !systemPrompt.isEmpty()) {
            appendLine(prompt, systemPrompt);
            appendLine(prompt, "");
        }

        for (Message message : messages) {
            formatMessage(prompt, message);
        }
        append(prompt, "<|Assistant|>");

        return prompt.toString();
    }

    private static void formatMessage(StringBuilder dialogue, Message message) {
        String role    = message.getRole();
        String content = message.getContent();

        if ("user".equals(role)) {
            append(dialogue, "<|User|>");
            append(dialogue, content);
        } else if ("assistant".equals(role)) {
            append(dialogue, "<|Assistant|>");
            append(dialogue, content);
            append(dialogue, "<|end_of_sentence|>");
        }
    }
}