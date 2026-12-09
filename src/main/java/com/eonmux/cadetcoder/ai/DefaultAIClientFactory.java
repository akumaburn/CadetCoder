package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.net.BackendLink;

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
 */
public record DefaultAIClientFactory(ClientSettings settings, RequestShaping shaping, Clock clock)
        implements AIClientFactory {

    @Override
    public AIClient createLocalAIClient() {
        return new LocalAIClient(settings.ai(), settings.ui(), shaping, BackendLink.shared(clock));
    }

    @Override
    public AIClient createAPIClient() {
        return new APIClient(settings.ai(), settings.ui(), shaping.images(),
                             BackendLink.shared(clock));
    }
}
