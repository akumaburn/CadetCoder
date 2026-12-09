package com.eonmux.cadetcoder.net;

import java.net.http.HttpClient;
import java.time.Clock;
import java.util.Objects;

/**
 * What a backend reaches its provider through: the client its requests are sent on, and the clock
 * it reads the time from.
 *
 * <p>The two travel together because both are what a test stands a fake in for, so that a
 * provider is answered without the network and a wait it asks for is measured from a moment the
 * test states.</p>
 *
 * <p>Immutable, and safe to share between threads: both parts are.</p>
 *
 * @param client what requests are sent on
 * @param clock  the time: the moment a request is signed at, and the moment a provider's request
 *               to wait until a stated date is measured from
 */
public record BackendLink(HttpClient client, Clock clock) {

    /**
     * @param client what requests are sent on
     * @param clock  the time the backend reads
     */
    public BackendLink {
        Objects.requireNonNull(client, "client");
        Objects.requireNonNull(clock, "clock");
    }

    /**
     * @param clock the time the backend reads
     * @return the client every provider call in this process shares, with that clock
     */
    public static BackendLink shared(Clock clock) {
        return new BackendLink(AbstractLLMBackend.sharedTransport(), clock);
    }
}
