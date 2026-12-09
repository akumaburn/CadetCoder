package com.eonmux.cadetcoder.ai.templates;

import java.util.List;

/**
 * Llama 2 template implementation.
 * Format: <s>[INST] <<SYS>>\nsystem\n<</SYS>>\n\nuser [/INST] assistant </s>
 */
public final class LlamaTemplate extends AbstractChatTemplate {

    private static final String INSTRUCTION_OPEN = "[INST] ";

    public LlamaTemplate() {
        super("llama2", "Llama 2 chat format");
    }

    @Override
    public String formatConversation(String systemPrompt, List<Message> messages) {
        StringBuilder prompt = new StringBuilder("<s>");
        // The system block opens the first instruction itself, so the first user message then
        // continues it rather than opening one of its own.
        String firstUserOpening = INSTRUCTION_OPEN;
        if (systemPrompt != null && !systemPrompt.isEmpty()) {
            appendLine(prompt, "[INST] <<SYS>>");
            appendLine(prompt, systemPrompt);
            appendLine(prompt, "<</SYS>>");
            appendLine(prompt, "");
            firstUserOpening = "";
        }
        appendTurns(prompt, messages, firstUserOpening);
        if (messages.isEmpty() || !"assistant".equals(messages.get(messages.size() - 1).getRole())) {
            append(prompt, " ");
        }
        return prompt.toString();
    }

    private static void appendTurns(StringBuilder prompt, List<Message> messages, String firstUserOpening) {
        String userOpening = firstUserOpening;
        for (int i = 0; i < messages.size(); i++) {
            Message message = messages.get(i);
            if ("user".equals(message.getRole())) {
                append(prompt, userOpening);
                append(prompt, message.getContent());
                append(prompt, " [/INST]");
                userOpening = INSTRUCTION_OPEN;
            } else if ("assistant".equals(message.getRole())) {
                append(prompt, " ");
                append(prompt, message.getContent());
                if (i < messages.size() - 1) {
                    append(prompt, " </s>");
                }
            }
        }
    }
}
