package com.eonmux.cadetcoder.net;

import java.time.Duration;

/**
 * Typed failure raised when a call to an LLM provider does not yield a model reply.
 *
 * <p>A transport or API error returned as ordinary completion text (e.g.
 * {@code "Error: Request failed with status 403"}) flows up the pipeline as if the model had
 * answered it, so a completely failed request is indistinguishable from a successful one and the
 * process still exits 0. Failures therefore travel on their own channel: callers either receive the
 * model's answer or an {@code LLMException}.</p>
 *
 * <p>It is deliberately <em>unchecked</em>. {@link LLMBackend#complete}, {@code AIClient.complete}
 * and {@code CompletionService.complete} declare no checked failure, and a caller that wraps AI
 * calls in {@code catch (Exception e)} turns the failure into its normal error path (a non-zero
 * exit code) with no code of its own.</p>
 *
 * <p>The message is written for the user: it names the provider, the model and the HTTP status, says
 * what to do about it, and carries at most a short, redacted excerpt of the provider's response body
 * — never the whole body, and never an API key.</p>
 */
public class LLMException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Failure category. Determines whether a retry can possibly help. */
    public enum Kind {
        /** 401/403, or missing credentials: a retry can never help. */
        AUTH,
        /** 429: the provider asked us to slow down. */
        RATE_LIMITED,
        /**
         * The account cannot pay for the request: no balance, an expired plan, or a usage
         * allowance used up. Not retryable, although some providers send it as HTTP 429; see
         * {@link LLMAccountLimitException}.
         */
        ACCOUNT_LIMIT,
        /** 400 and other terminal client errors: the request itself is wrong. */
        BAD_REQUEST,
        /** 5xx: the provider is broken or overloaded right now. */
        SERVER_ERROR,
        /** IO failure, connect/read timeout, or HTTP 408: the endpoint could not be reached. */
        TRANSPORT,
        /** HTTP 200 whose payload carries no usable completion (unparseable, no choices, no content). */
        PROTOCOL,
        /** Every attempt succeeded at the HTTP level but produced no text at all. */
        EMPTY_RESPONSE,
        /**
         * The caller asked the request to stop, so it never finished.
         *
         * <p>Not retryable, and deliberately not {@link #TRANSPORT}. Reported as one, an
         * interruption would say the endpoint could not be reached -- untrue, and it sends the
         * reader after a problem that is not there. Worse, transport failures are retryable, so a
         * deliberate stop would be offered back to the user as something to try again.</p>
         */
        STOPPED,
        /** Anything not covered above. */
        UNKNOWN;

        /** @return whether failures of this kind are worth retrying. */
        public boolean isRetryable() {
            return this == RATE_LIMITED || this == SERVER_ERROR || this == TRANSPORT;
        }
    }

    /** Placeholder used when the provider is unknown, so messages never read "null". */
    static final String UNKNOWN_PROVIDER = "unknown";

    private final Kind     kind;
    private final String   provider;
    private final String   model;
    private final String   endpoint;
    private final int      statusCode;
    private final String   bodyExcerpt;
    private final Duration retryAfter;

    /**
     * @param kind     failure category, never null
     * @param message  user-facing, actionable description
     * @param exchange what is known of the exchange that failed, never null; a {@code null}
     *                 provider in it is reported as {@value #UNKNOWN_PROVIDER}
     * @param cause    underlying exception, may be null
     */
    public LLMException(Kind kind, String message, ProviderExchange exchange, Throwable cause) {
        super(message, cause);
        if (kind == null) {
            throw new IllegalArgumentException("kind must not be null");
        }
        if (exchange == null) {
            throw new IllegalArgumentException("exchange must not be null");
        }
        this.kind        = kind;
        this.provider    = providerLabel(exchange.provider());
        this.model       = exchange.model();
        this.endpoint    = exchange.endpoint();
        this.statusCode  = exchange.statusCode();
        this.bodyExcerpt = exchange.bodyExcerpt();
        this.retryAfter  = exchange.retryAfter();
    }

    public Kind getKind() {
        return kind;
    }

    public String getProvider() {
        return provider;
    }

    public String getModel() {
        return model;
    }

    public String getEndpoint() {
        return endpoint;
    }

    /** @return the HTTP status, or 0 when the request never produced a response. */
    public int getStatusCode() {
        return statusCode;
    }

    /** @return a short, redacted excerpt of the provider's response body, or null. */
    public String getBodyExcerpt() {
        return bodyExcerpt;
    }

    /** @return the provider's {@code Retry-After} hint, or null when it did not send one. */
    public Duration getRetryAfter() {
        return retryAfter;
    }

    /** @return whether retrying this exact request could plausibly succeed. */
    public boolean isRetryable() {
        return kind.isRetryable();
    }

    /**
     * Appends a provider-supplied excerpt to a message, when there is one worth showing.
     * Keeps the caller's message readable when the provider returned nothing useful.
     */
    static String withExcerpt(String message, String bodyExcerpt) {
        if (bodyExcerpt == null || bodyExcerpt.isBlank()) {
            return message;
        }
        return message + " Provider said: " + bodyExcerpt;
    }

    /** Renders {@code model 'x' } for messages, or an empty string when the model is unknown. */
    static String modelPhrase(String model) {
        return (model == null || model.isBlank()) ? "" : " model '" + model + "'";
    }

    /** Renders a provider label that never reads "null". */
    static String providerLabel(String provider) {
        return (provider == null || provider.isBlank()) ? UNKNOWN_PROVIDER : provider;
    }

    /**
     * A request that stopped because the caller asked it to.
     *
     * <p>Built here so every route to an interruption says the same thing. There are two: the
     * backend, where the interrupt lands on the thread waiting for the response, and
     * {@code CompletionService}, where it lands on a thread waiting to retry. Reported differently they
     * described the same key press as two unrelated events, and only one of them said what had
     * actually happened.</p>
     *
     * @param provider the provider that was being asked, may be null
     * @param model    the model the request named, may be null
     * @param endpoint the URL the request was going to, may be null
     * @param cause    the interruption
     * @return the failure to throw
     */
    public static LLMException stopped(String provider, String model, String endpoint,
                                       Throwable cause) {
        return new LLMException(Kind.STOPPED,
                                "The request to provider '" + providerLabel(provider) + "'"
                                        + modelPhrase(model) + " was stopped before the model"
                                        + " answered.",
                                ProviderExchange.to(provider, model, endpoint), cause);
    }
}
