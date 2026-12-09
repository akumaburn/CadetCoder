package com.eonmux.cadetcoder.net;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Why a Chat Completions reply carries no text, phrased for a protocol error.
 *
 * <p>Named rather than reported as "no content": a user who is told only that the message was
 * empty cannot tell an exhausted output budget from a filtered reply from a model that answered
 * with a tool call, and those three want three different actions.</p>
 *
 * <p>Stateless, and therefore safe to use from any thread.</p>
 */
final class ReplyAbsence {

    private ReplyAbsence() {
    }

    /**
     * @param message      the first choice's message, empty when there is none
     * @param finishReason the first choice's {@code finish_reason}, or {@code null}
     * @return a detail string that always begins with {@link ChatCompletionContent#NO_CONTENT}
     */
    static String describe(Map<?, ?> message, String finishReason) {
        if ("length".equals(finishReason)) {
            return outOfBudget(message);
        }
        if ("content_filter".equals(finishReason)) {
            return ChatCompletionContent.NO_CONTENT
                   + ": the provider filtered the reply (finish_reason: content_filter)";
        }
        if (message.get("tool_calls") instanceof List<?> calls && !calls.isEmpty()) {
            // Reached only when the calls named no tool; one that did was handed back as text.
            return ChatCompletionContent.NO_CONTENT + ": the model answered with a tool call that names no tool";
        }
        StringBuilder detail = new StringBuilder(ChatCompletionContent.NO_CONTENT);
        String        fields = fieldNames(message);
        if (!fields.isEmpty()) {
            detail.append(": the message carried ").append(fields).append(" and no text");
        }
        if (finishReason != null) {
            detail.append(" (finish_reason: ").append(finishReason).append(')');
        }
        return detail.toString();
    }

    /**
     * A turn that stopped at the output limit.
     *
     * <p>Thinking named separately because the two want the same action for different reasons, and
     * a user who is told only "output limit" on a reasoning model will raise the limit by a little
     * and hit it again. A model that thinks before it answers charges the thinking to the same
     * budget, so the answer needs room for both.</p>
     */
    private static String outOfBudget(Map<?, ?> message) {
        return ChatCompletionContent.NO_CONTENT + (ChatCompletionContent.firstReasoning(message) != null
                ? ": the model spent its whole output budget thinking and never reached an"
                  + " answer (finish_reason: length). A reasoning model charges its reasoning"
                  + " to the same budget. Raise ai.maxTokens, or set it to 0 to ask for no"
                  + " ceiling at all"
                : ": the model reached its output limit before it wrote any"
                  + " (finish_reason: length). Raise ai.maxTokens, or set it to 0 to ask for"
                  + " no ceiling at all");
    }

    /** The message's own field names, minus the ones that say nothing about the absence. */
    private static String fieldNames(Map<?, ?> message) {
        Set<String> names = new LinkedHashSet<>();
        for (Object key : message.keySet()) {
            String name = String.valueOf(key);
            if (!"role".equals(name)) {
                names.add(name);
            }
        }
        return String.join(", ", names);
    }
}
