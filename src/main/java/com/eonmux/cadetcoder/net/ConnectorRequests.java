package com.eonmux.cadetcoder.net;


import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.function.Supplier;

/**
 * How a request to one Chat Completions connector is addressed and authenticated: the query
 * parameters it requires on every URL, the credential carried the way it asks, and the headers it
 * requires on every request.
 *
 * <p>Shared by the blocking and the streamed send, so a streamed request authenticates and
 * identifies itself exactly as the plain one does -- the gateway session headers included.</p>
 *
 * <p>Thread-safe: everything is fixed at construction, and the credential source is as thread-safe
 * as the requests that read it.</p>
 */
final class ConnectorRequests {

    /**
     * Where the credential comes from, asked again for every request.
     *
     * <p>Not a {@code String}. A credential that expires during a run is one this tool has: the
     * GitHub Copilot token lives about twenty-five minutes, and the client holding it is cached
     * until the model or the login changes. Frozen at construction, it was still being sent hours
     * later -- so any agent run longer than the token's life began failing with 401s that
     * {@code RetryPolicy} rightly refuses to retry, and nothing in the process could recover.</p>
     *
     * <p>A supplier is the seam that fixes it without every provider paying for it: a fixed key is
     * a supplier that returns the same string, and the one provider whose credential moves hands
     * down a source that refreshes. It is read in {@link #post} -- the single point where the
     * credential reaches the wire -- so the freshest token is used for each request.</p>
     */
    private final Supplier<String>    apiKeySource;
    private final AuthScheme          authScheme;
    private final Map<String, String> extraHeaders;
    private final Map<String, String> queryParams;

    /**
     * @param settings the connector's credential and its source, its auth scheme ({@code null}
     *                 means a bearer token), and the headers and query parameters it requires on
     *                 every request
     */
    ConnectorRequests(BackendSettings settings) {
        this.apiKeySource = settings.credentialSource();
        this.authScheme   = settings.authSchemeOr(AuthScheme.BEARER);
        this.extraHeaders = settings.headers();
        this.queryParams  = settings.queryParams();
    }

    /** @return how the credential is carried */
    AuthScheme authScheme() {
        return authScheme;
    }

    /**
     * The URL with the connector's query parameters appended, in the order they were configured.
     *
     * @param url the URL to address
     * @return the URL to send to
     */
    String address(String url) {
        if (queryParams.isEmpty()) {
            return url;
        }
        StringBuilder sb = new StringBuilder(url);
        boolean first = !url.contains("?");
        for (Map.Entry<String, String> e : queryParams.entrySet()) {
            sb.append(first ? '?' : '&');
            sb.append(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8));
            sb.append('=');
            sb.append(URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8));
            first = false;
        }
        return sb.toString();
    }

    /**
     * One JSON POST, authenticated and carrying the connector's headers.
     *
     * @param url            where to send it, already {@linkplain #address addressed}
     * @param json           the body
     * @param timeoutSeconds how long to wait for the response headers
     * @return the request, ready to send
     */
    HttpRequest post(String url, String json, int timeoutSeconds) {
        HttpRequest.Builder builder = HttpRequests.to(URI.create(url))
                .timeout(Duration.ofSeconds(timeoutSeconds))
                .header("Content-Type", "application/json");
        AuthHeaders.apply(builder, authScheme, apiKeySource.get());
        for (Map.Entry<String, String> h : extraHeaders.entrySet()) {
            builder.header(h.getKey(), h.getValue());
        }
        return builder.POST(HttpRequest.BodyPublishers.ofString(json)).build();
    }
}
