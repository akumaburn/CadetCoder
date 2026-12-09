package com.eonmux.cadetcoder.net;

/**
 * The provider answered HTTP 200 with a payload that carries no usable completion: unparseable
 * JSON, no choices/candidates, or a message without content. The call failed even though the
 * transport succeeded, so it must not be handed to callers as if it were the model's answer.
 */
public final class LLMProtocolException extends LLMException {

    private static final long serialVersionUID = 1L;

    /** The status every protocol failure arrives under: the exchange itself succeeded. */
    private static final int OK = 200;

    /**
     * @param provider provider id or host label
     * @param model    model name, may be null
     * @param endpoint request URL, may be null
     * @param detail   what was wrong with the payload
     */
    public LLMProtocolException(String provider, String model, String endpoint, String detail) {
        this(ProviderExchange.to(provider, model, endpoint).answered(OK, null), detail, null);
    }

    private LLMProtocolException(ProviderExchange exchange, String detail, Throwable cause) {
        super(Kind.PROTOCOL,
              "Provider '" + providerLabel(exchange.provider()) + "' returned an unusable response"
                      + modelPhrase(exchange.model()) + ": " + (detail != null && !detail.isBlank()
                                                                ? detail : "no completion content")
                      + ".",
              exchange, cause);
    }

    /**
     * A 200 whose body could not be read as the protocol's JSON at all.
     *
     * @param provider provider id or host label
     * @param model    model name, may be null
     * @param endpoint request URL, may be null
     * @param cause    the parser's failure, kept as the cause
     * @return the failure to throw
     */
    static LLMProtocolException unparseable(String provider, String model, String endpoint,
                                            Exception cause) {
        return new LLMProtocolException(ProviderExchange.to(provider, model, endpoint).answered(OK, null),
                                        "failed to parse response: " + cause.getMessage(), cause);
    }
}
