package com.eonmux.cadetcoder.net;

/**
 * Every attempt reached the provider but produced no text at all. Raised rather than answered with
 * an empty string, which would make a total failure look like a successful, blank answer.
 */
public final class LLMEmptyResponseException extends LLMException {

    private static final long serialVersionUID = 1L;

    public LLMEmptyResponseException(String provider, String model, int attempts) {
        super(Kind.EMPTY_RESPONSE,
              "AI completion failed after " + attempts + " attempt" + (attempts == 1 ? "" : "s")
                      + ": provider '" + providerLabel(provider) + "'" + modelPhrase(model)
                      + " returned an empty response.",
              ProviderExchange.to(provider, model, null), null);
    }
}
