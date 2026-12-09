package com.eonmux.cadetcoder.net;

import com.eonmux.cadetcoder.logging.CadetLogger;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.Optional;

/**
 * The JSON every backend writes to a provider and reads back from it.
 *
 * <p>Read in one place so that a reply that is not an object fails the same way for every backend:
 * as an {@link LLMProtocolException} naming the parser's complaint, with the parser's failure kept as
 * the cause and the stack trace in the log file, and nothing printed here.</p>
 *
 * <p>Stateless, and therefore safe to use from any thread.</p>
 */
final class ProviderJson {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final TypeReference<Map<String, Object>> OBJECT = new TypeReference<>() { };

    private ProviderJson() {
    }

    /**
     * A request body as JSON.
     *
     * @param body the body a backend assembled from strings, numbers, booleans, lists and maps
     * @return its JSON
     * @throws IllegalStateException when the body holds something JSON cannot carry, which no body
     *                               a backend assembles does
     */
    static String request(Map<String, Object> body) {
        try {
            return MAPPER.writeValueAsString(body);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize a request body", e);
        }
    }

    /**
     * Reads a completion reply.
     *
     * @param body     the provider's response body
     * @param exchange who answered, for the failure
     * @param reader   the backend reading it, which names the log line
     * @return the body as a map, never null
     * @throws LLMProtocolException when the body is not a JSON object
     */
    static Map<String, Object> reply(String body, ProviderExchange exchange, Class<?> reader) {
        return replyObject(body, exchange, reader).orElseThrow(() -> new LLMProtocolException(
                exchange.provider(), exchange.model(), exchange.endpoint(),
                "failed to parse response: the body is empty or JSON null"));
    }

    /**
     * Reads a completion reply that may be the literal JSON null, which parses cleanly and holds
     * no completion.
     *
     * @param body     the provider's response body
     * @param exchange who answered, for the failure
     * @param reader   the backend reading it, which names the log line
     * @return the body as a map, or nothing when there is no body or it is JSON null
     * @throws LLMProtocolException when the body is neither a JSON object nor JSON null; the
     *                              parser's complaint is in the log and the failure's cause
     */
    static Optional<Map<String, Object>> replyObject(String body, ProviderExchange exchange,
                                                     Class<?> reader) {
        try {
            return Optional.ofNullable(body == null ? null : MAPPER.readValue(body, OBJECT));
        } catch (JsonProcessingException e) {
            // To the log alone: the failure is thrown, and whoever handles it tells the person.
            CadetLogger.getLogger(reader).errorToFile(reader.getSimpleName()
                                                      + ": failed to parse response", e);
            throw LLMProtocolException.unparseable(exchange.provider(), exchange.model(),
                                                   exchange.endpoint(), e);
        }
    }
}
