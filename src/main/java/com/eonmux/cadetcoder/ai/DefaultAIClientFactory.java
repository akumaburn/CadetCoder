package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.net.BackendLink;
import com.eonmux.cadetcoder.util.Ticker;

import java.time.Clock;

/**
 * Default implementation of AIClientFactory that creates real AI clients.
 *
 * <p>Immutable: it holds the settings the clients are built with. Both clients probe and ask on
 * the client every provider call in the process shares.</p>
 *
 * @param settings the run's settings the clients connect with and trace by
 * @param shaping  what each request is shaped with before it goes out
 * @param clock    what the wait an endpoint asks for until a stated date is measured from
 * @param ticker   what the time a request took is measured on
 */
public record DefaultAIClientFactory(ClientSettings settings, RequestShaping shaping, Clock clock,
                                     Ticker ticker)
        implements AIClientFactory {

    @Override
    public AIClient createLocalAIClient() {
        return new LocalAIClient(settings, shaping, BackendLink.shared(clock), ticker);
    }

    @Override
    public AIClient createAPIClient() {
        return new APIClient(settings, shaping.images(), BackendLink.shared(clock), ticker);
    }
}
