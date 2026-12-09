package com.eonmux.cadetcoder.net;

import com.eonmux.cadetcoder.ai.metrics.ReportedUsage;
import com.eonmux.cadetcoder.ai.metrics.TokenUsage;
import com.eonmux.cadetcoder.security.SecretRedactor;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A Chat Completions reply assembled from the lines of its event stream, one line at a time.
 *
 * <p>Each {@code data:} line carries a chunk whose {@code delta} adds to the reply's content or to
 * the model's reasoning; the reasoning is also handed to a listener as it arrives, so a reasoning
 * model's thinking can be watched while it is thought.</p>
 *
 * <p>Confined to the thread reading the stream.</p>
 */
final class StreamedReply {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final TypeReference<Map<String, Object>> CHUNK = new TypeReference<>() { };

    /** How much of an unrecognised line a failure quotes. */
    private static final int LINE_EXCERPT = 120;

    private final ProviderExchange          target;
    private final CompletionStream.Listener listener;
    private final StringBuilder             content   = new StringBuilder();
    private final StringBuilder             reasoning = new StringBuilder();

    /**
     * @param target   who is answering, for the failures a line can raise
     * @param listener told about reasoning deltas as they arrive; may be {@code null}
     */
    StreamedReply(ProviderExchange target, CompletionStream.Listener listener) {
        this.target   = target;
        this.listener = listener;
    }

    /**
     * Takes one line of the stream.
     *
     * @param line the line, without its terminator
     * @return whether the stream said it was done
     * @throws LLMProtocolException  when the line is not this protocol, or carries the provider's
     *                               error object
     * @throws LLMTransportException when the line is a chunk cut off in flight
     */
    boolean accept(String line) {
        String payload = payloadOf(line);
        if (payload == null || payload.isEmpty()) {
            return false;
        }
        if ("[DONE]".equals(payload)) {
            return true;
        }
        Map<String, Object> chunk = chunk(payload);
        if (chunk != null) {
            take(chunk, payload);
        }
        return false;
    }

    /** @return what the stream has produced so far */
    CompletionStream.Result result() {
        return CompletionStream.Result.streamed(content.toString(), reasoning.toString());
    }

    /** The JSON a line carries, or {@code null} for a line that carries none. */
    private String payloadOf(String line) {
        if (carriesNothing(line)) {
            return null;
        }
        if (line.startsWith("data:")) {
            return line.substring("data:".length()).trim();
        }
        // Some smaller servers separate their JSON from any framing and send the chunk bare.
        // A line that opens with the brace of a chunk is read as one; anything else is a
        // protocol slip worth naming rather than dropping.
        String bare = line.stripLeading();
        if (bare.startsWith("{")) {
            return bare;
        }
        throw new LLMProtocolException(target.provider(), target.model(), target.endpoint(),
                "unrecognised line in stream: " + SecretRedactor.redact(
                        line.length() > LINE_EXCERPT ? line.substring(0, LINE_EXCERPT) : line));
    }

    /**
     * Whether a line is a blank separator, an SSE comment, or SSE framing this protocol does not
     * use: an event name, an id, or a reconnection delay.
     */
    private static boolean carriesNothing(String line) {
        return line == null || line.isEmpty() || line.startsWith(":")
               || line.startsWith("event:") || line.startsWith("id:") || line.startsWith("retry:");
    }

    /** One chunk, read as JSON. */
    private Map<String, Object> chunk(String payload) {
        try {
            return MAPPER.readValue(payload, CHUNK);
        } catch (JsonProcessingException e) {
            throw unreadable(payload, e);
        }
    }

    /**
     * Why a chunk could not be read: cut off in flight, which another attempt can help, or never
     * this protocol at all, which it cannot. The same structural rule {@link TransientPayload}
     * applies to a whole body.
     */
    private LLMException unreadable(String payload, JsonProcessingException cause) {
        if (TransientPayload.isTransient(payload)) {
            return LLMTransportException.incompleteResponse(target, TransientPayload.describe(payload), cause);
        }
        return LLMProtocolException.unparseable(target.provider(), target.model(), target.endpoint(),
                                                cause);
    }

    private void take(Map<String, Object> chunk, String payload) {
        if (chunk.containsKey("error")) {
            throw new LLMProtocolException(target.provider(), target.model(), target.endpoint(),
                                           TransientPayload.describe(payload));
        }
        // The provider's own token counts arrive on their own final chunk, with no choices on it.
        if (chunk.get("usage") != null) {
            ReportedUsage.report(TokenUsage.from(chunk).orElse(null));
        }
        deltaOf(chunk).ifPresent(delta -> {
            appendReasoning(delta, "reasoning_content");
            appendReasoning(delta, "reasoning");
            if (delta.get("content") instanceof String piece && !piece.isEmpty()) {
                content.append(piece);
            }
        });
    }

    /** The first choice's delta, when the chunk carries one. */
    private static Optional<Map<?, ?>> deltaOf(Map<String, Object> chunk) {
        if (!(chunk.get("choices") instanceof List<?> choices) || choices.isEmpty()) {
            return Optional.empty();
        }
        if (choices.get(0) instanceof Map<?, ?> choice && choice.get("delta") instanceof Map<?, ?> delta) {
            return Optional.of(delta);
        }
        return Optional.empty();
    }

    /** Appends one reasoning field of a delta, and tells the listener about it. */
    private void appendReasoning(Map<?, ?> delta, String field) {
        if (delta.get(field) instanceof String piece && !piece.isEmpty()) {
            reasoning.append(piece);
            if (listener != null) {
                listener.reasoningDelta(piece);
            }
        }
    }
}
