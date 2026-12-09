package com.eonmux.cadetcoder.logging;

import com.eonmux.cadetcoder.security.SecretRedactor;

import java.util.HashMap;
import java.util.Map;

/**
 * A request sent to a model provider, as the session log is told about it.
 *
 * @param model      the model asked
 * @param endpoint   where the request was sent
 * @param payload    the request body exactly as sent; may be {@code null}
 * @param parameters the request parameters; may be {@code null}
 */
public record LoggedModelRequest(String model, String endpoint, String payload,
                                 Map<String, Object> parameters) {

    /**
     * Builds what a request log entry records, with every credential removed.
     *
     * @return the metadata map, safe to write
     */
    Map<String, String> metadata() {
        // The size is measured before redaction, so it still describes what was actually sent.
        int payloadSize = payload != null ? payload.length() : 0;

        Map<String, String> metadata = new HashMap<>();
        metadata.put("model", model);
        metadata.put("endpoint", endpoint);
        metadata.put("payloadSize", String.valueOf(payloadSize));
        metadata.put("fullPayload", redactedPayload());
        if (parameters != null) {
            parameters.forEach((name, value) -> metadata.put("param_" + name, String.valueOf(value)));
        }
        return metadata;
    }

    /** @return the body as it may be written down */
    String redactedPayload() {
        return SecretRedactor.redact(payload);
    }
}
