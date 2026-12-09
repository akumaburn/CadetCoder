package com.eonmux.cadetcoder.auth;

import com.eonmux.cadetcoder.net.BoundedHttp;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * Sends the Copilot login's requests to GitHub over HTTP, each within a deadline that covers the
 * body as well as the headers.
 *
 * <p>Stateless apart from the shared client, which is thread-safe, so one instance serves every
 * caller.</p>
 */
public final class HttpCopilotTransport implements CopilotTransport {

    /**
     * Ceiling for each call, body included.
     *
     * <p>The request timeout bounds the wait for HEADERS only, so without this a call that stops
     * mid-body blocks the caller forever. A wedged auth call leaves the user staring at a device
     * code that will never be accepted.</p>
     */
    private static final int DEADLINE_SECONDS = 60;

    /**
     * The one client every instance sends on, made on the first call that needs it.
     *
     * <p>Shared rather than built per instance: an instance is made for every status check and
     * every AI client, while {@link HttpClient} owns a connection pool and a selector thread and is
     * thread-safe. Held in its own class so that a status check, which never reaches the network,
     * does not start that thread.</p>
     */
    private static final class Client {
        static final HttpClient SHARED = HttpClient.newBuilder()
                                                   .connectTimeout(Duration.ofSeconds(15))
                                                   .build();
    }

    @Override
    public Reply send(HttpRequest request) throws IOException, InterruptedException {
        HttpResponse<String> response = BoundedHttp.send(Client.SHARED, request, DEADLINE_SECONDS);
        return new Reply(response.statusCode(), response.body());
    }
}
