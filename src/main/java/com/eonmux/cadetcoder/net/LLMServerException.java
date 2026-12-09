package com.eonmux.cadetcoder.net;

/**
 * The provider failed on its own side (HTTP 5xx). Retryable with backoff; when the retries are
 * exhausted the failure surfaces to the user as "try again later".
 */
public final class LLMServerException extends LLMException {

    private static final long serialVersionUID = 1L;

    /** @param exchange the failed exchange, carrying its 5xx status and the provider's excerpt */
    LLMServerException(ProviderExchange exchange) {
        super(Kind.SERVER_ERROR,
              withExcerpt(buildMessage(exchange), exchange.bodyExcerpt()),
              exchange, null);
    }

    private static String buildMessage(ProviderExchange exchange) {
        return "Provider '" + providerLabel(exchange.provider()) + "' returned a server error (HTTP "
                + exchange.statusCode() + ")"
                + modelPhrase(exchange.model()) + " after exhausting retries. The provider is unavailable;"
                + " please try again later.";
    }
}
