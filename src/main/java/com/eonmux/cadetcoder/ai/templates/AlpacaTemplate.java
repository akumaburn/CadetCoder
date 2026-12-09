package com.eonmux.cadetcoder.ai.templates;

import java.util.List;

/**
 * Alpaca template implementation.
 * Uses instruction/input/response format.
 */
public final class AlpacaTemplate extends AbstractChatTemplate {

    private static final String PREAMBLE = """
            Below is an instruction that describes a task, paired with an input that provides further context.
            Write a response that appropriately completes the request.

            """;

    public AlpacaTemplate() {
        super("alpaca", "Alpaca instruction format for fine-tuned models");
    }

    @Override
    public String formatConversation(String systemPrompt, List<Message> messages) {
        StringBuilder prompt = new StringBuilder(PREAMBLE);
        appendLine(prompt, "### Instruction:");
        if (systemPrompt != null && !systemPrompt.isEmpty()) {
            appendLine(prompt, systemPrompt);
        }
        appendLine(prompt, "");
        appendExchange(prompt, messages);
        return prompt.toString();
    }

    /**
     * The input and response sections, ending on an open response when the assistant has not
     * answered yet.
     *
     * <p>Shared with the variant that puts the system prompt in the content, which differs only in
     * what comes before these sections.</p>
     *
     * @param prompt   the prompt being built
     * @param messages the conversation
     */
    static void appendExchange(StringBuilder prompt, List<Message> messages) {
        boolean hasInput = false;
        for (Message message : messages) {
            if ("user".equals(message.getRole())) {
                if (!hasInput) {
                    appendLine(prompt, "### Input:");
                    hasInput = true;
                }
                appendLine(prompt, message.getContent());
            } else if ("assistant".equals(message.getRole())) {
                appendResponse(prompt);
                appendLine(prompt, message.getContent());
            }
        }
        if (messages.stream().noneMatch(m -> "assistant".equals(m.getRole()))) {
            appendResponse(prompt);
        }
    }

    private static void appendResponse(StringBuilder prompt) {
        appendLine(prompt, "");
        appendLine(prompt, "### Response:");
    }
}
