package com.eonmux.cadetcoder.net;

import com.eonmux.cadetcoder.ai.parsing.toolcalls.ToolCalls;

import java.util.List;
import java.util.Map;

/**
 * The reply a Bedrock Converse response carries, read from its output message's content blocks.
 *
 * <p>Stateless, and therefore safe to use from any thread.</p>
 */
final class ConverseReply {

    /** The base detail, worded as the other backends word theirs. */
    private static final String NO_CONTENT = "no content found in message";

    /** What Converse calls a turn that ran out of output budget. */
    private static final String MAX_TOKENS_STOP = "max_tokens";

    private ConverseReply() {
    }

    /**
     * The reply text.
     *
     * @param result   the parsed response
     * @param exchange who answered, for the failure
     * @return the text, or the tool calls written as text
     * @throws LLMProtocolException when the reply carries neither, naming why
     */
    static String textOf(Map<String, Object> result, ProviderExchange exchange) {
        String text = replyText(result);
        if (!text.isEmpty()) {
            return text;
        }
        // A toolUse block is an answer, not an absence. See ToolCalls#textFor.
        String toolCalls = ToolCalls.textFor(replyBlocks(result));
        if (!toolCalls.isEmpty()) {
            return toolCalls;
        }
        throw new LLMProtocolException(exchange.provider(), exchange.model(), exchange.endpoint(),
                                       absenceDetail(result));
    }

    /**
     * The text of every content block in the reply's message.
     *
     * @param result the parsed Converse response
     * @return the joined text, empty when the reply carries none
     */
    private static String replyText(Map<String, Object> result) {
        StringBuilder joined = new StringBuilder();
        for (Object block : replyBlocks(result)) {
            if (block instanceof Map<?, ?> b && b.get("text") instanceof String text) {
                joined.append(text);
            }
        }
        return joined.toString();
    }

    /**
     * The content blocks of the reply's message.
     *
     * @param result the parsed Converse response
     * @return the blocks, empty when the reply is not shaped as one
     */
    private static List<?> replyBlocks(Map<String, Object> result) {
        if (result.get("output") instanceof Map<?, ?> output
            && output.get("message") instanceof Map<?, ?> message
            && message.get("content") instanceof List<?> blocks) {
            return blocks;
        }
        return List.of();
    }

    /**
     * Why a reply carries no text, phrased for a protocol error.
     *
     * <h2>Why the stop reason is read rather than ignored</h2>
     *
     * <p>Converse says why it stopped in {@code stopReason}, and the answer changes what the reader
     * should do about it. A turn that spent its whole budget before writing anything comes back as
     * {@code max_tokens} with an empty content list, and reported as a bare "no content found in
     * message" it reads as a broken provider rather than as a limit that can be raised. This wire
     * omits {@code maxTokens} entirely when no ceiling was asked for, so reaching it means the
     * model's own ceiling was reached and the request is what has to get smaller.</p>
     *
     * @param result the parsed Converse response
     * @return a detail string for the protocol error
     */
    private static String absenceDetail(Map<String, Object> result) {
        Object stopReason = result.get("stopReason");
        if (MAX_TOKENS_STOP.equals(stopReason)) {
            return NO_CONTENT + ": the model reached its output limit before it wrote any"
                   + " (stopReason: " + MAX_TOKENS_STOP + "). Raise ai.maxTokens if you set one;"
                   + " otherwise the model's own ceiling was reached and the request has to be made"
                   + " smaller";
        }
        if ("content_filtered".equals(stopReason) || "guardrail_intervened".equals(stopReason)) {
            return NO_CONTENT + ": the provider filtered the reply (stopReason: " + stopReason + ")";
        }
        if ("tool_use".equals(stopReason)) {
            // Reached only when the blocks named no tool; one that did was handed back as text.
            return NO_CONTENT + ": the model stopped to call a tool but named none"
                   + " (stopReason: tool_use)";
        }
        if (stopReason instanceof String reason && !reason.isBlank()) {
            return NO_CONTENT + " (stopReason: " + reason + ")";
        }
        return NO_CONTENT;
    }
}
