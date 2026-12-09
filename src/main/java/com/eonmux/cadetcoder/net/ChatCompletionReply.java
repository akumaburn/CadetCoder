package com.eonmux.cadetcoder.net;

import com.eonmux.cadetcoder.ui.ThinkingView;

import java.util.Map;

/**
 * The reply a Chat Completions connector handed back, whether as one body or as a stream, with the
 * reasoning beside it filed for the view.
 *
 * <p>Stateless, and therefore safe to use from any thread.</p>
 */
final class ChatCompletionReply {

    private ChatCompletionReply() {
    }

    /**
     * The reply a parsed response body carries.
     *
     * @param result   the parsed response
     * @param exchange who answered, for the failure
     * @return the reply text
     * @throws LLMProtocolException when the response carries no reply, naming why
     */
    static String textOf(Map<String, Object> result, ProviderExchange exchange) {
        if (!ChatCompletionContent.hasChoices(result)) {
            throw new LLMProtocolException(exchange.provider(), exchange.model(), exchange.endpoint(),
                                           "no completion choices returned");
        }
        // Every shape this protocol puts an answer in, read in one place: see
        // ChatCompletionContent for the ones that are not a plain string.
        String text = ChatCompletionContent.firstChoiceText(result)
                .orElseThrow(() -> new LLMProtocolException(
                        exchange.provider(), exchange.model(), exchange.endpoint(),
                        ChatCompletionContent.absenceDetail(result)));
        // A reasoning model's thought, reported in a field beside the answer, is part of
        // what this provider said. Filed for the view while the reply itself is unchanged.
        ChatCompletionContent.firstChoiceReasoning(result)
                .filter(reasoning -> !reasoning.equals(text))
                .ifPresent(ThinkingView::reported);
        return text;
    }

    /**
     * The plain body a stream request was answered with, once it is known to be whole.
     *
     * <p>The same structural checks the blocking send applies to a 200 hold here too -- a body
     * carrying the provider's overload notice, or cut off mid-JSON, is a transport failure a retry
     * can help, not a protocol error a retry cannot.</p>
     *
     * @param plainBody the body the provider sent instead of an event stream
     * @param exchange  who answered, for the failure
     * @return the body, unchanged
     * @throws LLMTransportException when the body is transient
     */
    static String intactBody(String plainBody, ProviderExchange exchange) {
        if (TransientPayload.isTransient(plainBody)) {
            throw LLMTransportException.incompleteResponse(exchange, TransientPayload.describe(plainBody), null);
        }
        return plainBody;
    }

    /**
     * Applies the streamed result's contract, which is {@link ChatCompletionContent}'s: content
     * wins whenever it carries text, and the reasoning field is read only when it does not, the
     * unfinished-thought case a too-small output budget produces. The reasoning beside a reply is
     * filed for the view, which shows it once -- the live stream having already shown it while it
     * was being thought.
     *
     * @param result   what the event stream yielded
     * @param exchange who answered, for the failure
     * @return the reply text
     * @throws LLMProtocolException when the stream carried neither content nor reasoning
     */
    static String streamed(CompletionStream.Result result, ProviderExchange exchange) {
        String content   = result.content();
        String reasoning = result.reasoning();
        if (content == null || content.isEmpty()) {
            if (reasoning == null || reasoning.isEmpty()) {
                throw new LLMProtocolException(exchange.provider(), exchange.model(), exchange.endpoint(),
                                               "no completion content in stream");
            }
            return reasoning;
        }
        if (reasoning != null && !reasoning.isBlank() && !reasoning.equals(content)) {
            ThinkingView.reported(reasoning);
        }
        return content;
    }
}
