package com.eonmux.cadetcoder.net;

import java.time.Duration;

/**
 * One exchange with a provider, as far as it got: who was asked, for which model, at which address,
 * and what came back.
 *
 * <p>Every typed failure names these same facts, and so does every step that can raise one. Carried
 * as one value, a failure is built from what the exchange already knows rather than from six loose
 * arguments of which three are strings that are easy to pass in the wrong order.</p>
 *
 * <p>Immutable, and therefore safe to share between threads.</p>
 *
 * @param provider    provider id or host label, may be null
 * @param model       model name, may be null
 * @param endpoint    request URL or base URL, may be null
 * @param statusCode  the HTTP status, or 0 when no response was received
 * @param bodyExcerpt a short, already redacted excerpt of the response body, may be null
 * @param retryAfter  the provider's {@code Retry-After} hint, may be null
 */
public record ProviderExchange(String provider,
                               String model,
                               String endpoint,
                               int statusCode,
                               String bodyExcerpt,
                               Duration retryAfter) {

    /**
     * An exchange that has not been answered, or never will be.
     *
     * @param provider provider id or host label, may be null
     * @param model    model name, may be null
     * @param endpoint request URL or base URL, may be null
     * @return the exchange, with no status, excerpt or retry hint
     */
    public static ProviderExchange to(String provider, String model, String endpoint) {
        return new ProviderExchange(provider, model, endpoint, 0, null, null);
    }

    /**
     * The same exchange, sent to another address.
     *
     * @param address where the request went
     * @return a copy naming that address
     */
    ProviderExchange at(String address) {
        return new ProviderExchange(provider, model, address, statusCode, bodyExcerpt, retryAfter);
    }

    /**
     * The same exchange, answered.
     *
     * @param status  the HTTP status the provider answered with
     * @param excerpt a short, redacted excerpt of what it said, may be null
     * @return a copy carrying the answer
     */
    public ProviderExchange answered(int status, String excerpt) {
        return new ProviderExchange(provider, model, endpoint, status, excerpt, retryAfter);
    }

    /**
     * The same exchange, with the provider's hint of when to ask again.
     *
     * @param hint the parsed {@code Retry-After}, may be null
     * @return a copy carrying the hint
     */
    public ProviderExchange withRetryAfter(Duration hint) {
        return new ProviderExchange(provider, model, endpoint, statusCode, bodyExcerpt, hint);
    }
}
