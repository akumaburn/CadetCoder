package com.eonmux.cadetcoder.ai.templates;

import java.util.List;

/**
 * ChatML template implementation.
 * Format: <|im_start|>role\ncontent<|im_end|>
 */
public final class ChatMLTemplate extends AbstractChatTemplate {

    private static final String GENERATION_PROMPT = "<|im_start|>assistant\n";

    public ChatMLTemplate() {
        super("chatml", "ChatML format used by models like GPT-4");
    }

    @Override
    public String formatConversationWithTools(String systemPrompt, List<Message> messages, List<Tool> tools) {
        StringBuilder prompt = new StringBuilder();
        append(prompt, ChatMLToolBlock.render(systemPrompt, tools));
        appendMessages(prompt, messages);
        append(prompt, GENERATION_PROMPT);
        return prompt.toString();
    }

    @Override
    public String formatConversation(String systemPrompt, List<Message> messages) {
        StringBuilder prompt = new StringBuilder();
        if (systemPrompt != null && !systemPrompt.isEmpty()) {
            appendLine(prompt, "<|im_start|>system");
            append(prompt, systemPrompt);
            appendLine(prompt, "<|im_end|>");
        }
        appendMessages(prompt, messages);
        append(prompt, GENERATION_PROMPT);
        return prompt.toString();
    }

    @Override
    public boolean supportsTools() {
        return true;
    }

    @Override
    public boolean supportsReasoning() {
        return true;
    }

    private static void appendMessages(StringBuilder prompt, List<Message> messages) {
        for (Message message : messages) {
            appendMessage(prompt, message);
        }
    }

    private static void appendMessage(StringBuilder dialogue, Message message) {
        appendLine(dialogue, "<|im_start|>" + message.getRole());
        if ("assistant".equals(message.getRole()) && message.getReasoningContent() != null) {
            appendLine(dialogue, "<think>");
            appendLine(dialogue, message.getReasoningContent());
            appendLine(dialogue, "</think>");
            appendLine(dialogue, "");
        }
        append(dialogue, message.getContent());
        appendLine(dialogue, "<|im_end|>");
        for (ToolCall toolCall : message.getToolCalls()) {
            appendLine(dialogue, "<tool_call>");
            appendLine(dialogue, ToolJson.toolCall(toolCall.getName(), toolCall.getArguments()));
            appendLine(dialogue, "</tool_call>");
        }
    }
}
