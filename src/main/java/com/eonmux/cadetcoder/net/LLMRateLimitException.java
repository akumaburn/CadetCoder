package com.eonmux.cadetcoder.net;

import java.time.Duration;

/**
 * The provider rate-limited the request (HTTP 429). Retryable, and carries the provider's
 * {@code Retry-After} hint when it sent one so the backoff can honour it.
 */
public final class LLMRateLimitException extends LLMException {

    private static final long serialVersionUID = 1L;

    /**
     * @param exchange the limited exchange, carrying its status (normally 429), an already truncated
     *                 and redacted excerpt of the response, and the provider's retry hint
     */
    public LLMRateLimitException(ProviderExchange exchange) {
        super(Kind.RATE_LIMITED,
              withExcerpt(buildMessage(exchange), exchange.bodyExcerpt()),
              exchange, null);
    }

    private static String buildMessage(ProviderExchange exchange) {
        Duration retryAfter = exchange.retryAfter();
        String wait = retryAfter != null
                ? " Retry after " + Math.max(1, retryAfter.toSeconds()) + "s."
                : " Please retry later.";
        return "Rate limited by provider '" + providerLabel(exchange.provider()) + "'"
                + modelPhrase(exchange.model())
                + " (HTTP " + exchange.statusCode() + ") after exhausting retries." + wait;
    }
}
