package com.eonmux.cadetcoder.ai;

/**
 * Who answers the requests a run puts to a model.
 *
 * <p>{@link CompletionService} asks this when it has not chosen a client yet, and again after
 * {@code login} or {@code models select} told it to choose afresh. The program's choice is
 * {@link ClientSelection}, which reads the configuration and probes the endpoints it names.</p>
 *
 * <p>Implementations are thread-safe: the service asks from whichever thread made the request.</p>
 */
public interface ModelChoice {

    /**
     * The client for the model this tool is configured to use.
     *
     * @return the client, or {@code null} when no provider answered
     */
    AIClient choose();

    /**
     * A client for another model of the configured provider, reached with the same account.
     *
     * @param model the model to ask
     * @return the client, or {@code null} when no provider is configured or it is not one this tool
     *         knows
     */
    AIClient forModel(String model);
}
