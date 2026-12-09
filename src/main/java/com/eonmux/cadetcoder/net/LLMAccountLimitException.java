package com.eonmux.cadetcoder.net;

/**
 * The provider refused the request because the account cannot pay for it: the balance is empty,
 * the subscription expired, or the plan's usage allowance for the period is used up.
 *
 * <p>Sent by some providers as HTTP 429, the status of a rate limit, and told apart only by a code
 * in the body. It is not retried. A rate limit clears in seconds, and these clear only when somebody
 * pays or a usage window of hours resets. Retries do not end, so a retried refusal would hold the
 * run until then and never report the reason.</p>
 */
public final class LLMAccountLimitException extends LLMException {

    private static final long serialVersionUID = 1L;

    /**
     * @param exchange     the refused exchange: provider, model, endpoint, status and excerpt
     * @param businessCode the provider's own code for the refusal
     * @param advice       what the provider's own setup makes worth checking, may be null
     */
    LLMAccountLimitException(ProviderExchange exchange, String businessCode, String advice) {
        super(Kind.ACCOUNT_LIMIT,
              withExcerpt(buildMessage(exchange, businessCode, advice), exchange.bodyExcerpt()),
              exchange, null);
    }

    private static String buildMessage(ProviderExchange exchange, String businessCode, String advice) {
        String model = exchange.model();
        return "Provider '" + providerLabel(exchange.provider()) + "' refused the request for"
                + (modelPhrase(model).isEmpty() ? " the configured model" : modelPhrase(model))
                + " because the account has no allowance left for it (HTTP " + exchange.statusCode()
                + ", code " + businessCode + "). A retry cannot succeed until the balance is topped"
                + " up, the plan's usage period resets, or the plan includes this model."
                + (advice == null || advice.isBlank() ? "" : " " + advice);
    }
}
