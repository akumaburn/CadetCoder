package com.eonmux.cadetcoder.auth;

import java.io.IOException;
import java.net.http.HttpRequest;

/**
 * Where the Copilot login's requests to GitHub are sent, and what comes back.
 *
 * <p>The login and the token exchange talk to GitHub through this and nothing else, so a test
 * stands a fake in for GitHub and states what it answers. The program sends through
 * {@link HttpCopilotTransport}.</p>
 *
 * <p>An implementation must be safe to use from any thread.</p>
 */
@FunctionalInterface
public interface CopilotTransport {

    /**
     * What GitHub answered.
     *
     * @param status the HTTP status
     * @param body   the response body
     */
    record Reply(int status, String body) {
    }

    /**
     * Sends one request and waits for the whole answer.
     *
     * @param request the request
     * @return the status and the body
     * @throws IOException          when GitHub cannot be reached, or the answer does not arrive in time
     * @throws InterruptedException when the waiting thread is interrupted
     */
    Reply send(HttpRequest request) throws IOException, InterruptedException;
}
