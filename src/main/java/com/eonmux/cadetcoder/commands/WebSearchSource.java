package com.eonmux.cadetcoder.commands;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;

/**
 * Where {@code websearch} sends a query and reads back what was found.
 *
 * <p>The port between the command and the network. The program asks the DuckDuckGo Instant Answer
 * API ({@link #duckDuckGo()}); a test answers with the page it is about, so that what the command
 * does with an answer -- the filters, the cap, the summary -- can be shown without reaching a real
 * search service.</p>
 *
 * <p>Implementations are thread-safe.</p>
 */
public interface WebSearchSource {

    /**
     * Asks about a query.
     *
     * @param query what to search for
     * @return the body the service answered with, and whether it was cut short
     * @throws IOException        if the service cannot be reached, refuses, or answers with a
     *                            failure
     * @throws URISyntaxException if the query does not make a valid request address
     */
    WebSearchPage fetch(String query) throws IOException, URISyntaxException;

    /** @return the DuckDuckGo Instant Answer API */
    static WebSearchSource duckDuckGo() {
        return new InstantAnswerFetch(URI.create("https://api.duckduckgo.com/"));
    }
}
