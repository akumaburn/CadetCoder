package com.eonmux.cadetcoder.logging;

import com.eonmux.cadetcoder.security.SecretRedactor;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * A model provider's answer to one request, as the session log is told about it.
 *
 * @param model      the model that was asked
 * @param body       the response body exactly as it arrived; may be {@code null}
 * @param duration   how long the request took, in milliseconds
 * @param statusCode the HTTP status of the response
 * @param headers    the response headers; may be {@code null}
 */
public record LoggedModelResponse(String model, String body, long duration, int statusCode,
                                  Map<String, String> headers) {

    /**
     * Builds what a response log entry records, with every credential removed.
     *
     * <p>It is the only thing standing between a provider's 401 -- the response most likely to
     * quote the offending key back -- and a file on disk that, unlike {@code config.json}, is not
     * owner-restricted. Response bodies are logged whatever the status code, and a rejected request
     * is exactly when a provider is most likely to quote the offending key back.</p>
     *
     * @return the metadata map, safe to write
     */
    Map<String, String> metadata() {
        // Measured before redaction so it still describes what actually arrived.
        int responseSize = body != null ? body.length() : 0;

        Map<String, String> metadata = new HashMap<>();
        metadata.put("model", model);
        metadata.put("duration", String.valueOf(duration));
        metadata.put("statusCode", String.valueOf(statusCode));
        metadata.put("responseSize", String.valueOf(responseSize));
        metadata.put("fullResponse", SecretRedactor.redact(body));

        // Headers are redacted more bluntly than the body: a header named authorization or
        // set-cookie IS a credential whatever its value looks like, so there is nothing to
        // recognise and no reason to gamble on a shape that does not match.
        if (headers != null) {
            headers.forEach((name, value) -> metadata.put("header_" + name.toLowerCase(Locale.getDefault()),
                                                          SecretRedactor.redactHeader(name, value)));
        }
        return metadata;
    }
}
