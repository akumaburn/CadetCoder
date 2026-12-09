package com.eonmux.cadetcoder.auth;

import java.io.IOException;
import java.net.http.HttpRequest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * GitHub, as far as a Copilot login can tell: each endpoint answers with the replies the test
 * queued for it, in order, and every request is kept for the test to read.
 *
 * <p>An endpoint with nothing queued, or a request after its queue ran out, fails the way an
 * unreachable GitHub does, so a test that did not expect a request finds out.</p>
 *
 * <p>Thread-safe: every method is synchronized.</p>
 */
final class FakeGitHub implements CopilotTransport {

    private final Map<String, Deque<Reply>> replies  = new HashMap<>();
    private final List<HttpRequest>         requests = new ArrayList<>();
    private final List<String>              shownAtEachRequest = new ArrayList<>();
    private final Supplier<String>          shown;

    /** A GitHub that does not look at what the person has been shown. */
    FakeGitHub() {
        this(() -> "");
    }

    /**
     * A GitHub that notes, at each request, what the person had been shown by then.
     *
     * @param shown what the person has been shown so far
     */
    FakeGitHub(Supplier<String> shown) {
        this.shown = shown;
    }

    /**
     * Queues an answer.
     *
     * @param url    the endpoint that answers
     * @param status the status it answers with
     * @param body   the body it answers with
     * @return this GitHub
     */
    synchronized FakeGitHub answers(String url, int status, String body) {
        replies.computeIfAbsent(url, ignored -> new ArrayDeque<>()).add(new Reply(status, body));
        return this;
    }

    @Override
    public synchronized Reply send(HttpRequest request) throws IOException {
        requests.add(request);
        shownAtEachRequest.add(shown.get());
        Deque<Reply> queued = replies.get(request.uri().toString());
        if (queued == null || queued.isEmpty()) {
            throw new IOException("GitHub was not expected to be asked " + request.uri());
        }
        return queued.poll();
    }

    /** @return every request sent, in the order it was sent */
    synchronized List<HttpRequest> requests() {
        return List.copyOf(requests);
    }

    /** @return what the person had been shown when each request was sent, in the same order */
    synchronized List<String> shownAtEachRequest() {
        return List.copyOf(shownAtEachRequest);
    }
}
