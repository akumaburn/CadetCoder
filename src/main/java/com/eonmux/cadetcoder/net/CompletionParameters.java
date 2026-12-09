package com.eonmux.cadetcoder.net;

import java.util.Map;

/**
 * The settings one completion request takes from the caller's parameters: how random the reply may
 * be, how long it may run, and how long to wait for the provider to start answering.
 *
 * <p>Every backend reads the same three keys; only the defaults differ between them. Read in one
 * place, a value of any numeric type is honoured, and an absent or non-numeric one falls back to the
 * default rather than failing the request.</p>
 *
 * <p>Immutable, and therefore safe to share between threads.</p>
 *
 * @param temperature    asked-for randomness
 * @param maxTokens      the output ceiling, or {@link OutputBudget#UNLIMITED} for none
 * @param timeoutSeconds how long to wait for the response headers
 */
record CompletionParameters(float temperature, int maxTokens, int timeoutSeconds) {

    /** The parameter naming the sampling temperature. */
    static final String TEMPERATURE = "temperature";

    /** The parameter naming the output ceiling. */
    static final String MAX_TOKENS = "maxTokens";

    /** The parameter naming the wait for the response headers, in seconds. */
    static final String COMPLETION_TIMEOUT = "completionTimeout";

    /**
     * Reads the settings, falling back to the defaults given for any that are absent.
     *
     * @param parameters            the caller's parameters, may be null
     * @param defaultTemperature    the temperature when none is given
     * @param defaultTimeoutSeconds the header wait when none is given
     * @return the settings for this request
     */
    static CompletionParameters read(Map<String, Object> parameters, float defaultTemperature,
                                     int defaultTimeoutSeconds) {
        return new CompletionParameters(
                number(parameters, TEMPERATURE, defaultTemperature).floatValue(),
                number(parameters, MAX_TOKENS, OutputBudget.UNLIMITED).intValue(),
                number(parameters, COMPLETION_TIMEOUT, defaultTimeoutSeconds).intValue());
    }

    /**
     * One numeric parameter.
     *
     * @param parameters the caller's parameters, may be null
     * @param key        the parameter to read
     * @param fallback   what to use when it is absent or not a number
     * @return the value
     */
    static Number number(Map<String, Object> parameters, String key, Number fallback) {
        if (parameters != null && parameters.get(key) instanceof Number value) {
            return value;
        }
        return fallback;
    }
}
