package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.net.BoundedBody;
import com.eonmux.cadetcoder.net.OutboundAddress;
import com.eonmux.cadetcoder.net.PinnedConnection;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.ProtocolException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Requests to an Instant Answer API: DuckDuckGo's, in the program.
 *
 * <p>The target is the fixed endpoint the program builds it with, so SSRF risk is low. As defence
 * in depth the fetch nonetheless screens every hop through {@link OutboundAddress}, connects to the
 * address that was screened, follows redirects by hand, and caps the response body at
 * {@link #MAX_RESPONSE_LENGTH}. Immutable and thread-safe.</p>
 */
final class InstantAnswerFetch implements WebSearchSource {

    /** Hard cap on the search-API response body to avoid unbounded memory use. */
    static final int MAX_RESPONSE_LENGTH = 1024 * 1024;

    /** Connect and read timeout for one hop of the search request. */
    private static final int FETCH_TIMEOUT_MILLIS = 10_000;

    /** Maximum redirects to follow manually (the API host is fixed; redirects are not expected). */
    private static final int MAX_REDIRECTS = 5;

    /** The API's address, to which the query is appended. */
    private final URI endpoint;

    /** @param endpoint the API's address, to which the query is appended */
    InstantAnswerFetch(URI endpoint) {
        this.endpoint = endpoint;
    }

    /**
     * Asks the API about a query.
     *
     * @param query what to search for
     * @return the body, and whether it was cut at {@link #MAX_RESPONSE_LENGTH}
     * @throws IOException        if a hop is refused, the redirect chain is malformed or too long, the
     *                            API answers with anything but 200, or the body cannot be read
     * @throws URISyntaxException if the query does not make a valid request address
     */
    @Override
    public WebSearchPage fetch(String query) throws IOException, URISyntaxException {
        String encodedQuery = URLEncoder.encode(query, StandardCharsets.UTF_8);
        String searchUrl    = endpoint + "?q=" + encodedQuery + "&format=json&no_html=1";
        return followed(new URI(searchUrl).toURL());
    }

    /** Fetches from {@code start}, following redirects by hand, each hop screened and pinned. */
    private static WebSearchPage followed(URL start) throws IOException {
        URL url = start;
        for (int redirectsRemaining = MAX_REDIRECTS; ; redirectsRemaining--) {
            HttpURLConnection connection = connected(url);
            try {
                int responseCode = connection.getResponseCode();
                if (!PinnedConnection.isRedirect(responseCode)) {
                    return body(connection, responseCode);
                }
                url = redirected(url, connection.getHeaderField("Location"), redirectsRemaining);
            } finally {
                connection.disconnect();
            }
        }
    }

    /**
     * A connection to the address that was screened.
     *
     * <p>Validating the name and then letting {@code openConnection()} resolve it a second time
     * would reach whatever that second answer said, which is the whole point of screening it at
     * all.</p>
     */
    private static HttpURLConnection connected(URL url) throws IOException {
        OutboundAddress screened = OutboundAddress.of(url);
        if (screened.refusal() != null) {
            throw new IOException(screened.refusal());
        }
        return PinnedConnection.open(url, screened.pinned(), FETCH_TIMEOUT_MILLIS);
    }

    /** Where a redirect leads, when it is one this fetch still follows. */
    private static URL redirected(URL from, String location, int redirectsRemaining)
            throws IOException {
        if (redirectsRemaining <= 0) {
            throw new ProtocolException("Too many redirects following search request");
        }
        if (location == null || location.trim().isEmpty()) {
            throw new ProtocolException("Redirect with no Location header");
        }
        return new URL(from, location.trim());
    }

    /** The body of a final answer, which has to be a 200. */
    private static WebSearchPage body(HttpURLConnection connection, int responseCode)
            throws IOException {
        if (responseCode != HttpURLConnection.HTTP_OK) {
            throw new ProtocolException("Search API error: " + responseCode);
        }
        StringBuilder response = new StringBuilder();
        boolean       truncated;
        try (InputStream body = connection.getInputStream()) {
            truncated = BoundedBody.readInto(body, StandardCharsets.UTF_8, MAX_RESPONSE_LENGTH,
                                             response);
        }
        return new WebSearchPage(response.toString(), truncated);
    }
}
