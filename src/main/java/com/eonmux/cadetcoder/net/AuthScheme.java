package com.eonmux.cadetcoder.net;

import java.net.http.HttpRequest;

/**
 * How a connector authenticates an outbound request. Mirrors the auth strategies
 * used by opencode's provider definitions.
 */
public enum AuthScheme {
    /** {@code Authorization: Bearer <key>} (OpenAI, OpenRouter, xAI, Groq, ...). */
    BEARER("Authorization", "Bearer "),
    /** {@code x-api-key: <key>} plus {@code anthropic-version} (Anthropic Messages API). */
    X_API_KEY("x-api-key", ""),
    /** {@code api-key: <key>} (Azure OpenAI). */
    API_KEY_HEADER("api-key", ""),
    /** {@code x-goog-api-key: <key>} (Google Generative AI / Gemini). */
    X_GOOG_API_KEY("x-goog-api-key", ""),
    /** AWS Signature V4 request signing (Amazon Bedrock without a bearer API key). */
    AWS_SIGV4(null, ""),
    /** No credential required (local servers such as llama-server / LM Studio / Ollama). */
    NONE(null, "");

    /** The header that carries the credential, or {@code null} when the scheme carries none. */
    private final String header;

    /** What stands in front of the credential in the header's value. */
    private final String valuePrefix;

    AuthScheme(String header, String valuePrefix) {
        this.header      = header;
        this.valuePrefix = valuePrefix;
    }

    /**
     * Adds the header this scheme authenticates with.
     *
     * <p>{@link #AWS_SIGV4} signs the whole request rather than carrying a header the caller can
     * add, and {@link #NONE} has nothing to carry. Neither is a failure; both simply add nothing.</p>
     *
     * @param builder the request being assembled
     * @param apiKey  the credential, neither {@code null} nor empty
     */
    void addTo(HttpRequest.Builder builder, String apiKey) {
        if (header != null) {
            builder.header(header, valuePrefix + apiKey);
        }
    }
}
