package com.eonmux.cadetcoder.net;

import com.eonmux.cadetcoder.ai.parsing.toolcalls.ToolCalls;

import java.util.List;
import java.util.Map;

/**
 * The reply a Gemini {@code generateContent} response carries, read from its first candidate.
 *
 * <p>Stateless, and therefore safe to use from any thread.</p>
 */
final class GeminiReply {

    /** The base detail, worded as the other backends word theirs. */
    private static final String NO_CONTENT = "no content found in message";

    /** What Gemini calls a turn that ran out of output budget. */
    private static final String MAX_TOKENS = "MAX_TOKENS";

    private GeminiReply() {
    }

    /**
     * The reply text.
     *
     * @param result   the parsed response
     * @param exchange who answered, for the failure
     * @return the text, or the function calls written as text
     * @throws LLMProtocolException when the reply carries neither, naming why
     */
    static String textOf(Map<String, Object> result, ProviderExchange exchange) {
        if (!(result.get("candidates") instanceof List<?> candidates) || candidates.isEmpty()) {
            throw new LLMProtocolException(exchange.provider(), exchange.model(), exchange.endpoint(),
                                           "no completion candidates returned");
        }
        Map<?, ?> candidate = candidates.get(0) instanceof Map<?, ?> first ? first : null;
        String text = candidateText(candidate);
        if (!text.isEmpty()) {
            return text;
        }
        // A functionCall part is an answer, not an absence. See ToolCalls#textFor.
        String toolCalls = ToolCalls.textFor(candidateParts(candidate));
        if (!toolCalls.isEmpty()) {
            return toolCalls;
        }
        throw new LLMProtocolException(exchange.provider(), exchange.model(), exchange.endpoint(),
                                       absenceDetail(candidate));
    }

    /**
     * The text of a candidate's content parts.
     *
     * @param candidate the first candidate, or {@code null} when it was not an object
     * @return the joined text, empty when the candidate carries none
     */
    private static String candidateText(Map<?, ?> candidate) {
        StringBuilder joined = new StringBuilder();
        for (Object part : candidateParts(candidate)) {
            if (part instanceof Map<?, ?> p && p.get("text") instanceof String text) {
                joined.append(text);
            }
        }
        return joined.toString();
    }

    /**
     * The content parts of a candidate.
     *
     * @param candidate the first candidate, or {@code null} when it was not an object
     * @return its parts, empty when it carries none
     */
    private static List<?> candidateParts(Map<?, ?> candidate) {
        if (candidate != null && candidate.get("content") instanceof Map<?, ?> content
            && content.get("parts") instanceof List<?> parts) {
            return parts;
        }
        return List.of();
    }

    /**
     * Why a candidate carries no text, phrased for a protocol error.
     *
     * <h2>Why the finish reason is read rather than ignored</h2>
     *
     * <p>Gemini reports a turn that ran out of output budget as a candidate with a
     * {@code finishReason} and no {@code content} key at all -- there is nothing to write when the
     * model never reached an answer. Read only for its parts, that candidate was indistinguishable
     * from a malformed payload, so the one fact worth reporting (the budget ran out, and which
     * setting raises it) was replaced by a flat "no content found in message" naming nothing the
     * reader could act on. {@code SAFETY} and {@code PROHIBITED_CONTENT} have the same shape and a
     * completely different remedy, which is the other half of the reason to name it.</p>
     *
     * @param candidate the first candidate, or {@code null} when it was not an object
     * @return a detail string for the protocol error
     */
    private static String absenceDetail(Map<?, ?> candidate) {
        Object reason = candidate == null ? null : candidate.get("finishReason");
        if (MAX_TOKENS.equals(reason)) {
            return NO_CONTENT + ": the model reached its output limit before it wrote any"
                   + " (finishReason: " + MAX_TOKENS + "). Raise ai.maxTokens, or set it to 0 to ask"
                   + " for no ceiling at all";
        }
        if ("SAFETY".equals(reason) || "PROHIBITED_CONTENT".equals(reason)
            || "BLOCKLIST".equals(reason)) {
            return NO_CONTENT + ": the provider filtered the reply (finishReason: " + reason + ")";
        }
        if (reason instanceof String named && !named.isBlank()) {
            return NO_CONTENT + " (finishReason: " + named + ")";
        }
        return NO_CONTENT;
    }
}
