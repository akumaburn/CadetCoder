package com.eonmux.cadetcoder.net;

import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Maps an HTTP outcome from a provider onto the {@link LLMException} hierarchy.
 *
 * <p>The status chooses the failure; the body, read by {@link ProviderErrorBody}, refines a 422
 * and a 429 and gives the message its excerpt; the headers, read by {@link RetryAfter} against the
 * moment the response arrived, say how long a rate limit asked to wait.</p>
 *
 * <p>Stateless, and therefore safe to use from any thread.</p>
 */
public final class LLMErrorMapper {

    private LLMErrorMapper() {
    }

    /**
     * Maps a non-200 response onto the matching typed failure.
     *
     * @param request    who was asked, for which model, at which address, as
     *                   {@link ProviderExchange#to} names it; must not be null
     * @param response   the provider's response, must not be null
     * @param answeredAt when the response arrived, which a wait the provider asks for until a
     *                   stated date is measured from
     * @return the typed failure
     */
    public static LLMException fromResponse(ProviderExchange request, HttpResponse<String> response,
                                            Instant answeredAt) {
        if (response == null) {
            throw new IllegalArgumentException("response must not be null");
        }
        return fromStatus(request, response.statusCode(), response.body(),
                          RetryAfter.from(response.headers(), answeredAt));
    }

    /**
     * Maps a status code (plus optional body and retry hint) onto the matching typed failure.
     *
     * @param request    who was asked, for which model, at which address, as
     *                   {@link ProviderExchange#to} names it; must not be null
     * @param statusCode the HTTP status; values other than a failure still produce a typed failure,
     *                   because callers only reach this method when the call did not succeed
     * @param body       the whole response body, may be null; only a short, redacted excerpt of it
     *                   reaches the failure
     * @param retryAfter how long the provider asked to be left alone, as {@link RetryAfter} reads
     *                   it from the response headers; null when it did not say
     * @return the typed failure
     */
    public static LLMException fromStatus(ProviderExchange request, int statusCode, String body,
                                          Duration retryAfter) {
        if (request == null) {
            throw new IllegalArgumentException("request must not be null");
        }
        ProviderExchange exchange = request.answered(statusCode, ProviderErrorBody.excerpt(body));
        if (statusCode == 429) {
            return refusalOrRateLimit(exchange, body, retryAfter);
        }
        return byStatus(exchange, body);
    }

    /** Every status but 429, which alone needs the retry hint. */
    private static LLMException byStatus(ProviderExchange exchange, String body) {
        int statusCode = exchange.statusCode();
        if (statusCode == 401 || statusCode == 403) {
            return new LLMAuthException(exchange);
        }
        if (statusCode == 408) {
            return LLMTransportException.timedOut(exchange);
        }
        if (statusCode >= 500 && statusCode <= 599) {
            return new LLMServerException(exchange);
        }
        if (statusCode >= 400 && statusCode <= 499) {
            return rejection(exchange, body);
        }
        return new LLMException(LLMException.Kind.UNKNOWN,
                                LLMException.withExcerpt(
                                        "Provider '" + LLMException.providerLabel(exchange.provider())
                                                + "' returned an unexpected HTTP " + statusCode
                                                + LLMException.modelPhrase(exchange.model()) + ".",
                                        exchange.bodyExcerpt()),
                                exchange, null);
    }

    /**
     * A 429: the account cannot pay, or the provider asked to slow down.
     *
     * <p>Matched on the full body for the reason given at
     * {@link ProviderErrorBody#refusedOverDataRetention}.</p>
     */
    private static LLMException refusalOrRateLimit(ProviderExchange exchange, String body,
                                                   Duration retryAfter) {
        String provider = exchange.provider();
        Optional<String> exhausted = ZaiPlatform.allowanceExhaustedCode(provider, body);
        if (exhausted.isPresent()) {
            return new LLMAccountLimitException(exchange, exhausted.get(),
                                                ZaiPlatform.adviceFor(provider, exhausted.get()));
        }
        if (ProviderErrorBody.quotaRanOut(body)) {
            return new LLMAccountLimitException(exchange, ProviderErrorBody.INSUFFICIENT_QUOTA, null);
        }
        return new LLMRateLimitException(exchange.withRetryAfter(retryAfter));
    }

    /** A terminal 4xx: refused over data retention, over the prompt's length, or simply refused. */
    private static LLMException rejection(ProviderExchange exchange, String body) {
        if (exchange.statusCode() == 422 && ProviderErrorBody.refusedOverDataRetention(body)) {
            return LLMBadRequestException.zeroDataRetentionUnavailable(exchange);
        }
        LLMContextOverflowException tooLong = LLMContextOverflowException.readFrom(exchange, body);
        if (tooLong != null) {
            return tooLong;
        }
        return new LLMBadRequestException(exchange);
    }
}
