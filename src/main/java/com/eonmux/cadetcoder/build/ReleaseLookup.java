package com.eonmux.cadetcoder.build;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Iterator;

/**
 * One call to the GitHub API's {@code releases/latest} for the repository stamped into
 * {@link BuildInfo}, and the release document it answers with.
 *
 * <p>Thread-safe: it holds no state, and the client is created once by its holder's class
 * initialisation.</p>
 */
final class ReleaseLookup implements ReleaseSource {

    private static final String LATEST_RELEASE_API = "https://api.github.com/repos/%s/releases/latest";

    private static final String CHECKSUM_ASSET = SelfUpdate.JAR_ASSET + ".sha256";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * Why the API refused a lookup.
     *
     * <p>GitHub counts unauthenticated lookups sixty to the hour by calling address, and on a
     * shared connection that is everyone's quota together -- the commonest reason a check that
     * worked yesterday answers nothing today. Said out loud rather than folded into "network may
     * be down", because the remedy is different: a token of one's own.</p>
     */
    private static final String REFUSED = "the GitHub API refused the lookup -- the address's share"
                                          + " of lookups is used up for this hour. Set GH_TOKEN or"
                                          + " GITHUB_TOKEN to check against your own quota.";

    /**
     * Asks the origin repository what its latest release is.
     *
     * @return the release, or no release when there is none, the repository is unknown to this
     *         build, or the network answer does not arrive; a refusal by the API says so
     */
    @Override
    public Answer latest() {
        String repo = BuildInfo.current().repo();
        if (repo == null) {
            return Answer.none();
        }
        try {
            HttpResponse<String> response = ClientHolder.CLIENT.send(
                    requestFor(repo), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 403 || response.statusCode() == 429) {
                return new Answer(null, REFUSED);
            }
            if (response.statusCode() != 200) {
                return Answer.none();
            }
            return Answer.of(parse(MAPPER.readTree(response.body())));
        } catch (InterruptedException interrupted) {
            // Restored, so the run shutting down keeps shutting down.
            Thread.currentThread().interrupt();
            return Answer.none();
        } catch (IOException | IllegalArgumentException | SecurityException unreached) {
            // Answered with "no release reached", which is what every caller here treats it as.
            return Answer.none();
        }
    }

    private static HttpRequest requestFor(String repo) {
        HttpRequest.Builder request = com.eonmux.cadetcoder.net.HttpRequests.to(
                URI.create(String.format(LATEST_RELEASE_API, repo)))
                .timeout(Duration.ofSeconds(10))
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "cadet/" + BuildInfo.current().version()
                                       + " (update check)");
        // GitHub allows an unauthenticated caller sixty of these an hour, counted by address --
        // which on a shared connection is everyone's quota together. A token lifts that to a
        // quota of its own, and is taken from the same environment every GitHub tool reads.
        String token = token();
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return request.GET().build();
    }

    /**
     * A GitHub token from the environment, if the user has one there.
     *
     * @return it, or {@code null} when there is none; never logged, never stored
     */
    private static String token() {
        for (String name : new String[] {"GH_TOKEN", "GITHUB_TOKEN"}) {
            String value = System.getenv(name);
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return null;
    }

    /**
     * The release document's facts, and the download address of its jar.
     *
     * <p>The jar is picked by the fixed name the release is published under,
     * {@code cadet-latest.jar}, so a release cannot be misread by the order its assets happen to
     * come back in. The checksum beside it is taken when it is there and left off when it is not:
     * verifying is a strengthening of the download, not a condition of it.</p>
     *
     * @param json the API's answer
     * @return the release, or {@code null} when the document is not a release or ships no jar
     */
    static Release parse(JsonNode json) {
        if (json == null || !json.isObject()
            || json.path("tag_name").asText("").isBlank()
            || json.path("draft").asBoolean(false)) {
            return null;
        }
        Assets assets = Assets.in(json.path("assets"));
        if (assets.jarUrl() == null) {
            return null;
        }
        return new Release(json.path("tag_name").asText(),
                           json.path("target_commitish").asText(null),
                           instant(json.path("published_at").asText(null)),
                           blankToNull(json.path("html_url").asText(null)),
                           assets.jarUrl(), assets.sha256Url());
    }

    /**
     * A moment written the way the API and the cache write one.
     *
     * @param text the ISO-8601 instant, or {@code null}
     * @return the moment, or {@code null} when the text is absent or not one
     */
    static Instant instant(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(text.trim());
        } catch (DateTimeParseException notAClockReading) {
            return null;
        }
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.trim();
    }

    /**
     * The download addresses a release document lists for the jar and its checksum.
     *
     * @param jarUrl    the jar's address, or {@code null} when the release ships none
     * @param sha256Url the checksum's address, or {@code null} when the release ships none
     */
    private record Assets(String jarUrl, String sha256Url) {

        static Assets in(JsonNode assets) {
            String             jarUrl    = null;
            String             sha256Url = null;
            Iterator<JsonNode> each      = assets.elements();
            while (each.hasNext()) {
                JsonNode asset = each.next();
                String   name  = asset.path("name").asText("");
                String   url   = asset.path("browser_download_url").asText("");
                if (name.isBlank() || url.isBlank()) {
                    continue;
                }
                if (name.equals(SelfUpdate.JAR_ASSET)) {
                    jarUrl = url;
                } else if (name.equals(CHECKSUM_ASSET)) {
                    sha256Url = url;
                }
            }
            return new Assets(jarUrl, sha256Url);
        }
    }

    /** Holds the one client, created the first time a lookup is made. */
    private static final class ClientHolder {
        private static final HttpClient CLIENT = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }
}
