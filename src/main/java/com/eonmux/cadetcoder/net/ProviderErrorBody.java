package com.eonmux.cadetcoder.net;

import com.eonmux.cadetcoder.security.SecretRedactor;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * What a provider's failed response body says: a short excerpt fit to show, and the few reasons
 * for a refusal that change what the failure is.
 *
 * <p>Two rules govern what ends up in the user's face: the body is cut to a short single-line
 * excerpt, because a full body is often kilobytes of JSON, and anything that looks like a
 * credential is redacted first, because providers routinely echo the offending key back in a 401
 * body.</p>
 *
 * <p>Stateless, and therefore safe to use from any thread.</p>
 */
final class ProviderErrorBody {

    /** Upper bound on the provider body excerpt carried in a failure message. */
    static final int MAX_BODY_EXCERPT = 200;

    /** The code OpenAI, and the services that copy its errors, send for a balance that ran out. */
    static final String INSUFFICIENT_QUOTA = "insufficient_quota";

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ProviderErrorBody() {
    }

    /**
     * Produces a short, single-line, credential-free excerpt of a provider response body.
     *
     * @param body the response body, may be null
     * @return the excerpt, or null when there is nothing worth showing
     */
    static String excerpt(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        String collapsed = WHITESPACE.matcher(body.trim()).replaceAll(" ");
        String redacted  = SecretRedactor.redact(collapsed);
        if (redacted.length() <= MAX_BODY_EXCERPT) {
            return redacted;
        }
        return redacted.substring(0, MAX_BODY_EXCERPT) + "...";
    }

    /**
     * Whether a 422 is the provider refusing rather than retain the request.
     *
     * <p>Matched on the FULL body, not the excerpt the message quotes: the excerpt is truncated, and
     * a marker that fell off the end would silently demote this to the generic rejection. Two
     * spellings are accepted -- the documented error code, and the prose the gateway actually
     * answers with -- because either alone is a single string owned by somebody else.</p>
     *
     * @param body the response body, may be null
     * @return whether it names zero data retention as the reason
     */
    static boolean refusedOverDataRetention(String body) {
        if (body == null) {
            return false;
        }
        String lower = body.toLowerCase(Locale.ROOT);
        return lower.contains("cmd_zdr_no_providers") || lower.contains("zero-data-retention");
    }

    /**
     * Whether a 429 says the account's quota ran out rather than that it asked too fast.
     *
     * <p>Read from {@code error.code} and {@code error.type} only. A 429 that carries the code is
     * refused again until somebody pays, and a retry that never ends would wait for that.</p>
     *
     * @param body the response body
     * @return whether either field is {@code insufficient_quota}
     */
    static boolean quotaRanOut(String body) {
        if (body == null || body.isBlank()) {
            return false;
        }
        try {
            JsonNode error = MAPPER.readTree(body).path("error");
            return INSUFFICIENT_QUOTA.equals(error.path("code").asText())
                   || INSUFFICIENT_QUOTA.equals(error.path("type").asText());
        } catch (JsonProcessingException notJson) {
            // An HTML page from a proxy, or a truncated body. It names no quota.
            return false;
        }
    }
}
