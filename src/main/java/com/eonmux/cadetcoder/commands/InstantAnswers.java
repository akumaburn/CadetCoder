package com.eonmux.cadetcoder.commands;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;

/**
 * The DuckDuckGo Instant Answer API's reply, as the result lines a summary is written from.
 *
 * <p>The reply is parsed, filtered by the caller's domains and sliced to the requested count
 * before the AI sees it, rather than passing the filters to the AI only as advisory prompt text.
 * Stateless and thread-safe.</p>
 */
final class InstantAnswers {

    /** What is said when results came back but none survived the domain filters. */
    static final String NO_MATCH = "No results matched the requested domain filters.";

    /** How the note about a reply cut short and left unreadable begins. */
    static final String TRUNCATED = "Search results were truncated at";

    private static final ObjectMapper JSON = new ObjectMapper();

    private InstantAnswers() {
    }

    /**
     * The result lines of one reply, filtered and sliced.
     *
     * <p>Falls back to the raw reply, which is already size-bounded, when it is not parseable JSON,
     * so an unexpected but complete payload still reaches the AI. A reply that was cut at the size
     * cap is likely malformed JSON (finding websearch-5), so it is never passed on raw: a clear
     * truncation note is returned instead.</p>
     *
     * @param page       the reply as read
     * @param maxResults how many results to keep at most
     * @param filter     which hosts to keep
     * @return one result per line, a note saying why there are none, or the raw reply
     */
    static String summarised(SearchPage page, int maxResults, DomainFilter filter) {
        String raw = page.body();
        if (raw == null || raw.trim().isEmpty()) {
            return "";
        }
        List<String> entries;
        try {
            entries = entries(JSON.readTree(raw));
        } catch (JsonProcessingException parseError) {
            return page.truncated()
                   ? TRUNCATED + " " + InstantAnswerFetch.MAX_RESPONSE_LENGTH
                     + " bytes and could not be parsed. No usable results available."
                   : raw;
        }
        List<String> kept = kept(entries, maxResults, filter);
        if (kept.isEmpty()) {
            return NO_MATCH;
        }
        StringBuilder out = new StringBuilder();
        for (String entry : kept) {
            out.append(entry).append(System.lineSeparator());
        }
        return out.toString();
    }

    /**
     * Whether a search produced nothing usable to summarize (finding websearch-4).
     *
     * <p>Covers an empty or blank reply and the two notes {@link #summarised} returns when no
     * entries survive or the reply was truncated and unparseable.</p>
     *
     * @param searchResults what {@link #summarised} returned
     * @return whether there is nothing to summarize
     */
    static boolean isEmpty(String searchResults) {
        if (searchResults == null || searchResults.trim().isEmpty()) {
            return true;
        }
        String trimmed = searchResults.trim();
        return trimmed.startsWith(NO_MATCH) || trimmed.startsWith(TRUNCATED);
    }

    /** Every result in the reply, the top-level abstract first when there is one. */
    private static List<String> entries(JsonNode root) {
        List<String> entries = new ArrayList<>();
        collectResultEntries(root.get("Results"), entries);
        collectResultEntries(root.get("RelatedTopics"), entries);

        JsonNode abstractUrl  = root.get("AbstractURL");
        JsonNode abstractText = root.get("AbstractText");
        if (abstractUrl != null && !abstractUrl.asText().isEmpty()) {
            String text = abstractText != null ? abstractText.asText() : "";
            entries.add(0, abstractUrl.asText() + (text.isEmpty() ? "" : " - " + text));
        }
        return entries;
    }

    /**
     * Collects {@code FirstURL}/{@code Text} pairs from a Results or RelatedTopics array node.
     *
     * @param arrayNode the array, or {@code null}
     * @param entries   the list being built, which this appends to
     */
    private static void collectResultEntries(JsonNode arrayNode, List<String> entries) {
        if (arrayNode == null || !arrayNode.isArray()) {
            return;
        }
        for (JsonNode node : arrayNode) {
            // RelatedTopics may nest a "Topics" array for grouped categories.
            JsonNode nested = node.get("Topics");
            if (nested != null && nested.isArray()) {
                collectResultEntries(nested, entries);
                continue;
            }
            JsonNode firstUrl = node.get("FirstURL");
            JsonNode text     = node.get("Text");
            if (firstUrl != null && !firstUrl.asText().isEmpty()) {
                String t = text != null ? text.asText() : "";
                entries.add(firstUrl.asText() + (t.isEmpty() ? "" : " - " + t));
            }
        }
    }

    /** The entries the filter keeps, up to {@code maxResults}. */
    private static List<String> kept(List<String> entries, int maxResults, DomainFilter filter) {
        List<String> kept = new ArrayList<>();
        for (String entry : entries) {
            if (filter.admits(hostOf(entry))) {
                kept.add(entry);
            }
            if (kept.size() >= maxResults) {
                break;
            }
        }
        return kept;
    }

    /** The host of the URL a result entry starts with, or {@code null} when it has none. */
    private static String hostOf(String entry) {
        int    sep     = entry.indexOf(" - ");
        String urlPart = sep >= 0 ? entry.substring(0, sep) : entry;
        try {
            return new URI(urlPart.trim()).getHost();
        } catch (URISyntaxException notAUrl) {
            return null;
        }
    }
}
