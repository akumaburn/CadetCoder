package com.eonmux.cadetcoder.net;

import com.eonmux.cadetcoder.ai.parsing.toolcalls.ToolCalls;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The reply an Anthropic Messages response carries, read from its content blocks.
 *
 * <p>Stateless, and therefore safe to use from any thread.</p>
 */
final class AnthropicReply {

    private AnthropicReply() {
    }

    /**
     * The reply text.
     *
     * @param result   the parsed response
     * @param exchange who answered, for the failure
     * @return the text, the thinking, or the tool calls written as text, in that order of preference
     * @throws LLMProtocolException when the reply carries none of them, naming why
     */
    static String textOf(Map<String, Object> result, ProviderExchange exchange) {
        if (!(result.get("content") instanceof List<?> blocks) || blocks.isEmpty()) {
            throw new LLMProtocolException(exchange.provider(), exchange.model(), exchange.endpoint(),
                                           "no completion content returned");
        }
        return replyIn(blocks).orElseThrow(() -> new LLMProtocolException(
                exchange.provider(), exchange.model(), exchange.endpoint(), absenceDetail(result, blocks)));
    }

    /** The reply the blocks carry, read in the order a reader of it would look for one. */
    private static Optional<String> replyIn(List<?> blocks) {
        String text = blockText(blocks, "text");
        if (!text.isEmpty()) {
            return Optional.of(text);
        }
        // A reply of thinking blocks alone, which extended thinking produces when it spends the
        // output budget before it writes an answer. Handing the thinking back reads as a reply in
        // the wrong shape, which the loop already knows how to answer; failing the request instead
        // ends the run. Same call as ChatCompletionContent makes for reasoning_content on the other
        // protocol.
        String thinking = blockText(blocks, "thinking");
        if (!thinking.isEmpty()) {
            return Optional.of(thinking);
        }
        // A tool_use block is an answer, not an absence: it names the command and its arguments as
        // plainly as any reply, and this API returns one whenever the model reads the command
        // catalogue in its prompt as a list of tools. Failing here ended the run over a reply that
        // said exactly what to do. Handed on as text, so the parsing engine sees it the way it sees
        // a call written in the reply itself.
        String toolCalls = ToolCalls.textFor(blocks);
        return toolCalls.isEmpty() ? Optional.empty() : Optional.of(toolCalls);
    }

    /**
     * Joins the text of every block of one type.
     *
     * @param blocks the reply's content blocks
     * @param type   the block type to read, {@code text} or {@code thinking}
     * @return the joined text, empty when no block of that type carries any
     */
    private static String blockText(List<?> blocks, String type) {
        StringBuilder joined = new StringBuilder();
        for (Object block : blocks) {
            if (block instanceof Map<?, ?> b && type.equals(b.get("type"))
                    && b.get(type) instanceof String s) {
                joined.append(s);
            }
        }
        return joined.toString();
    }

    /**
     * Why a reply with blocks carries no readable text.
     *
     * <p>Named rather than reported as "no content", because an exhausted output budget and a
     * refusal want different actions from whoever reads the message.</p>
     *
     * @param result the parsed reply
     * @param blocks its content blocks
     * @return a detail string for the protocol error
     */
    private static String absenceDetail(Map<String, Object> result, List<?> blocks) {
        Object stopReason = result.get("stop_reason");
        if ("max_tokens".equals(stopReason)) {
            // Not "raise ai.maxTokens" unconditionally: this API requires the field, so when no
            // ceiling was asked for the number sent is already the model's own published limit, and
            // asking above that is a 400. Raising the setting only helps when it is what capped the
            // reply.
            return "no content found in message: the model reached its output limit before it wrote"
                   + " any (stop_reason: max_tokens). This API always receives a limit. Raise"
                   + " ai.maxTokens if you set one; otherwise the model's own ceiling was reached"
                   + " and the request has to be made smaller";
        }
        String types = blockTypes(blocks);
        StringBuilder detail = new StringBuilder("no content found in message");
        if (!types.isEmpty()) {
            detail.append(": the reply carried ").append(types).append(" blocks and no text");
        }
        if (stopReason instanceof String reason && !reason.isBlank()) {
            detail.append(" (stop_reason: ").append(reason).append(')');
        }
        return detail.toString();
    }

    /** The types of the blocks, comma-separated, in the order they arrived. */
    private static String blockTypes(List<?> blocks) {
        StringBuilder types = new StringBuilder();
        for (Object block : blocks) {
            if (block instanceof Map<?, ?> b && b.get("type") instanceof String t) {
                types.append(types.length() == 0 ? "" : ", ").append(t);
            }
        }
        return types.toString();
    }
}
