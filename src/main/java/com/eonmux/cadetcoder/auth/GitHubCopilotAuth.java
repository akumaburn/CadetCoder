package com.eonmux.cadetcoder.auth;

import com.eonmux.cadetcoder.net.HttpRequests;
import com.eonmux.cadetcoder.logging.CadetLogger;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;

/**
 * Keeps a GitHub Copilot login usable: exchanges the long-lived GitHub OAuth token for the
 * short-lived Copilot API token used as the Bearer credential against
 * {@code https://api.githubcopilot.com}, and mints it again as it nears expiry.
 *
 * The persistent OAuth token is cached under {@code <baseDir>/copilot-auth.json} (see
 * {@link CopilotTokenFile}); it is obtained by {@link CopilotDeviceLogin}.
 *
 * <p>Thread-safe: the token cache is guarded by the instance's lock, and the exchange holds no
 * state of its own.</p>
 */
public final class GitHubCopilotAuth {

    private static final CadetLogger LOG = CadetLogger.getLogger(GitHubCopilotAuth.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    static final String COPILOT_TOKEN_URL = "https://api.github.com/copilot_internal/v2/token";

    /** How long the token exchange waits for the response headers. */
    private static final Duration HEADER_TIMEOUT = Duration.ofSeconds(20);

    /**
     * How long before its stated expiry a token is treated as spent.
     *
     * <p>A token that expires while a request is in flight fails that request, and the request may
     * be a long completion. Five minutes covers the slowest completion this tool waits for, so the
     * token handed out is good for the whole of the call it is handed out for.</p>
     */
    static final long REFRESH_MARGIN_SECONDS = 300L;

    /** Short-lived Copilot API token plus its expiry (epoch seconds). Immutable. */
    public static final class CopilotToken {
        private final String token;
        private final long   expiresAt;

        CopilotToken(String token, long expiresAt) {
            this.token     = token;
            this.expiresAt = expiresAt;
        }

        /** @return the token a request is authorised with */
        public String token() {
            return token;
        }

        /** @return when the token stops being accepted, in epoch seconds */
        public long expiresAt() {
            return expiresAt;
        }
    }

    /**
     * The last token obtained, kept only as long as it is good for.
     *
     * <p>Not static: a cache that outlives the object makes one test's login visible to the next,
     * and the object already lives exactly as long as the client that holds it. Guarded by
     * {@code this}.</p>
     */
    private CopilotToken cached;

    /** Where the long-lived OAuth token is kept between runs. */
    private final CopilotTokenFile tokenFile;

    /** What a token's expiry is judged against. */
    private final Clock clock;

    /** Where the exchange's request to GitHub is sent. */
    private final CopilotTransport transport;

    /**
     * @param baseDir   the base directory, which holds the long-lived OAuth token
     * @param clock     what a token's expiry is judged against
     * @param transport where the exchange's request to GitHub is sent
     */
    public GitHubCopilotAuth(Path baseDir, Clock clock, CopilotTransport transport) {
        this.tokenFile = new CopilotTokenFile(Objects.requireNonNull(baseDir, "baseDir"));
        this.clock     = Objects.requireNonNull(clock, "clock");
        this.transport = Objects.requireNonNull(transport, "transport");
    }

    /**
     * Whether a login is stored, read from disk without asking GitHub. Useful for a fast "logged
     * in?" status check.
     *
     * @param baseDir the base directory, which holds the long-lived OAuth token
     * @return whether a long-term GitHub OAuth token is stored there
     */
    public static boolean hasStoredLogin(Path baseDir) {
        return new CopilotTokenFile(Objects.requireNonNull(baseDir, "baseDir")).load() != null;
    }

    /**
     * Removes the stored GitHub OAuth token (logout).
     *
     * <p>A failed delete is raised rather than reported as a {@code false}. A {@code false} for
     * three different answers -- nothing was stored, the path could not be worked out, the delete
     * failed -- leaves the caller one message for all of them, so a token that could not be
     * removed would be announced as already absent while it stays on disk, still valid, still
     * authenticating this machine.</p>
     *
     * @param baseDir the base directory, which holds the long-lived OAuth token
     * @return {@code true} if a token file existed and was deleted, {@code false} if there was
     *         nothing stored
     * @throws IOException if the token could not be removed
     */
    public static boolean clearStoredLogin(Path baseDir) throws IOException {
        return new CopilotTokenFile(Objects.requireNonNull(baseDir, "baseDir")).clear();
    }

    // --- the exchange ----------------------------------------------------

    /**
     * Exchanges a GitHub OAuth token for a short-lived Copilot API token.
     *
     * @param oauthToken the long-lived token the device login obtained
     * @return the short-lived token
     * @throws IOException          when GitHub cannot be reached, or answers in a shape not expected
     * @throws InterruptedException when the waiting thread is interrupted
     */
    public CopilotToken exchangeForCopilotToken(String oauthToken) throws IOException, InterruptedException {
        HttpRequest req = HttpRequests.to(URI.create(COPILOT_TOKEN_URL))
                .timeout(HEADER_TIMEOUT)
                .header("Accept", "application/json")
                .header("Authorization", "token " + oauthToken)
                .header("User-Agent", "CadetCoder/1.0")
                .GET()
                .build();
        CopilotTransport.Reply res = transport.send(req);
        if (res.status() != 200) {
            throw new IllegalStateException("Copilot token exchange failed (status " + res.status() + ")");
        }
        return parseCopilotToken(res.body(), clock.instant().getEpochSecond());
    }

    /**
     * Reads the exchange's answer.
     *
     * @param json       the response body
     * @param nowSeconds when it arrived, in epoch seconds; an answer that names no expiry is given
     *                   one counted from then
     * @return the token
     * @throws JsonProcessingException when the body is not JSON
     */
    static CopilotToken parseCopilotToken(String json, long nowSeconds)
            throws JsonProcessingException {
        JsonNode n = MAPPER.readTree(json);
        String token = text(n, "token");
        if (token == null) {
            throw new IllegalStateException("Copilot token response missing 'token'");
        }
        long expiresAt = n.has("expires_at") ? n.get("expires_at").asLong()
                : (nowSeconds + 1500);
        return new CopilotToken(token, expiresAt);
    }

    /**
     * Returns a valid Copilot token if a stored OAuth token exists (refreshing as needed),
     * or null if the user has not yet logged in.
     *
     * <h2>Why this both caches and expires</h2>
     *
     * <p>A Copilot token lives about twenty-five minutes; the OAuth token it is minted from lives
     * until revoked. So the exchange has to be repeated during any run longer than that, and must
     * not be repeated for every request -- it is a network round trip to GitHub before the round
     * trip to the model. Holding it until shortly before it expires is both.</p>
     *
     * <p>Exchanging on every call while being called once, at client construction, would be the
     * worst of the two: the token minted fresh and then used until it is hours stale.</p>
     *
     * @return a token good for at least {@link #REFRESH_MARGIN_SECONDS} more, or {@code null} when
     *         there is no stored login or the exchange failed
     */
    public synchronized CopilotToken getValidCopilotToken() {
        if (isUsableAt(cached, clock.instant().getEpochSecond())) {
            return cached;
        }
        cached = null;
        String oauthToken = loadOAuthToken();
        if (oauthToken == null) {
            return null;
        }
        try {
            cached = exchangeForCopilotToken(oauthToken);
            return cached;
        } catch (IOException | IllegalStateException e) {
            LOG.warn("Failed to refresh Copilot token: " + e.getMessage());
            return null;
        } catch (InterruptedException e) {
            // Asked to stop while waiting for GitHub: no token, and the stop is left for the caller.
            Thread.currentThread().interrupt();
            LOG.warn("Failed to refresh Copilot token: interrupted");
            return null;
        }
    }

    /**
     * Whether a token can still be used.
     *
     * @param token      the token to judge, possibly {@code null}
     * @param nowSeconds the current time in epoch seconds
     * @return whether it exists and does not expire within the refresh margin
     */
    static boolean isUsableAt(CopilotToken token, long nowSeconds) {
        return token != null
               && token.token() != null
               && !token.token().isEmpty()
               && token.expiresAt() - REFRESH_MARGIN_SECONDS > nowSeconds;
    }

    // --- token persistence ----------------------------------------------

    /**
     * Writes the long-lived GitHub OAuth token to disk.
     *
     * <p>A failed write is raised rather than logged and passed over. Nothing holds the token in
     * memory -- every later credential lookup re-reads this file -- so a write that did not happen
     * means the login did not happen, and {@link CopilotDeviceLogin#login} went on to announce a
     * connection anyway. The user had already authorized the device code by then, and the next run
     * found no credential.</p>
     *
     * @param oauthToken the token to store
     * @throws IOException if the token could not be written, or something other than a file is
     *                     where it goes
     */
    void storeOAuthToken(String oauthToken) throws IOException {
        tokenFile.store(oauthToken);
    }

    /**
     * Refuses a place to store the OAuth token that something other than a file has taken.
     *
     * @throws IOException if something other than a regular file is where the token goes
     */
    void requireRoomForOAuthToken() throws IOException {
        tokenFile.requireRoom();
    }

    /** @return the stored OAuth token, or {@code null} when none is stored or it cannot be read */
    String loadOAuthToken() {
        return tokenFile.load();
    }

    private static String text(JsonNode n, String field) {
        return n != null && n.hasNonNull(field) ? n.get(field).asText() : null;
    }
}
