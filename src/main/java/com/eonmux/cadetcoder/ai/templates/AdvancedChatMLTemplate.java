package com.eonmux.cadetcoder.ai.templates;

import java.util.List;

/**
 * Advanced ChatML template with support for tools and reasoning.
 * This is a Java implementation of the complex Jinja2 template provided.
 */
public final class AdvancedChatMLTemplate extends AbstractChatTemplate {

    private static final String THINK_OPEN  = "<think>";
    private static final String THINK_CLOSE = "</think>";

    public AdvancedChatMLTemplate() {
        super("chatml-advanced", "Advanced ChatML with tools and reasoning support");
    }

    @Override
    public boolean supportsTools() {
        return true;
    }

    @Override
    public boolean supportsReasoning() {
        return true;
    }

    @Override
    public String formatConversation(String systemPrompt, List<Message> messages) {
        return formatConversationWithTools(systemPrompt, messages, null);
    }

    @Override
    public String formatConversationWithTools(String systemPrompt, List<Message> messages, List<Tool> tools) {
        StringBuilder prompt = new StringBuilder();
        appendSystemTurn(prompt, systemPrompt, tools);
        appendMessages(prompt, messages);
        append(prompt, "<|im_start|>assistant\n");
        return prompt.toString();
    }

    /**
     * The system turn: the tools block when there are tools, which carries the caller's system
     * prompt ahead of them, or the system prompt alone.
     */
    private static void appendSystemTurn(StringBuilder prompt, String systemPrompt, List<Tool> tools) {
        if (tools != null && !tools.isEmpty()) {
            append(prompt, ChatMLToolBlock.render(systemPrompt, tools));
        } else if (systemPrompt != null && !systemPrompt.isEmpty()) {
            appendLine(prompt, "<|im_start|>system");
            append(prompt, systemPrompt);
            appendLine(prompt, "<|im_end|>");
        }
    }

    private static void appendMessages(StringBuilder prompt, List<Message> messages) {
        int lastQueryIndex = findLastUserQuery(messages);
        for (int i = 0; i < messages.size(); i++) {
            Message message = messages.get(i);
            String  role    = message.getRole();
            if ("user".equals(role) || ("system".equals(role) && i > 0)) {
                appendLine(prompt, "<|im_start|>" + role);
                append(prompt, message.getContent());
                appendLine(prompt, "<|im_end|>");
            } else if ("assistant".equals(role)) {
                AssistantTurn turn = AssistantTurn.of(message);
                appendAssistantTurn(prompt, i > lastQueryIndex ? turn : turn.withoutReasoning(),
                                    message.getToolCalls());
            } else if ("tool".equals(role)) {
                appendToolResponse(prompt, messages, i);
            }
        }
    }

    /**
     * An assistant message's visible text and its reasoning, the reasoning taken out of a
     * {@code <think>} block in the text when it was not supplied separately.
     *
     * @param content   the visible text, never {@code null}
     * @param reasoning the reasoning, or {@code null} when there is none to show
     */
    private record AssistantTurn(String content, String reasoning) {

        static AssistantTurn of(Message message) {
            // Assistant messages may carry only tool calls and no textual content.
            String content   = message.getContent() != null ? message.getContent() : "";
            String reasoning = message.getReasoningContent();
            if (reasoning != null || !content.contains(THINK_CLOSE)) {
                return new AssistantTurn(content, reasoning);
            }
            int thinkEnd   = content.indexOf(THINK_CLOSE);
            int thinkStart = content.indexOf(THINK_OPEN);
            if (thinkStart < 0 || thinkEnd <= thinkStart) {
                return new AssistantTurn(content, null);
            }
            return new AssistantTurn(content.substring(thinkEnd + THINK_CLOSE.length()).trim(),
                                     content.substring(thinkStart + THINK_OPEN.length(), thinkEnd).trim());
        }

        /** The same turn as it reads before the latest user query, where reasoning is dropped. */
        AssistantTurn withoutReasoning() {
            return new AssistantTurn(content, null);
        }
    }

    private static void appendAssistantTurn(StringBuilder prompt, AssistantTurn turn,
                                            List<ToolCall> toolCalls) {
        appendLine(prompt, "<|im_start|>assistant");
        if (turn.reasoning() != null && !turn.reasoning().isEmpty()) {
            appendLine(prompt, THINK_OPEN);
            appendLine(prompt, turn.reasoning());
            appendLine(prompt, THINK_CLOSE);
            appendLine(prompt, "");
        }
        append(prompt, turn.content());
        for (ToolCall toolCall : toolCalls) {
            if (!turn.content().isEmpty()) {
                appendLine(prompt, "");
            }
            appendLine(prompt, "<tool_call>");
            append(prompt, ToolJson.toolCall(toolCall.getName(), toolCall.getArguments()));
            appendLine(prompt, "</tool_call>");
        }
        appendLine(prompt, "<|im_end|>");
    }

    /**
     * One tool response, folded into a single user turn with the responses next to it.
     *
     * @param prompt   the prompt being built
     * @param messages the whole conversation
     * @param index    where the tool response sits in it
     */
    private static void appendToolResponse(StringBuilder prompt, List<Message> messages, int index) {
        boolean opensTurn = index == 0 || !"tool".equals(messages.get(index - 1).getRole());
        if (opensTurn) {
            append(prompt, "<|im_start|>user");
        }
        appendLine(prompt, "");
        appendLine(prompt, "<tool_response>");
        appendLine(prompt, messages.get(index).getContent());
        append(prompt, "</tool_response>");

        boolean closesTurn = index == messages.size() - 1
                             || !"tool".equals(messages.get(index + 1).getRole());
        if (closesTurn) {
            appendLine(prompt, "<|im_end|>");
        }
    }

    private static int findLastUserQuery(List<Message> messages) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            Message message = messages.get(i);
            if ("user".equals(message.getRole()) && !isToolResponse(message.getContent())) {
                return i;
            }
        }
        return messages.size() - 1;
    }

    private static boolean isToolResponse(String content) {
        return content != null
               && content.trim().startsWith("<tool_response>")
               && content.trim().endsWith("</tool_response>");
    }
}
