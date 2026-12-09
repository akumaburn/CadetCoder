package com.eonmux.cadetcoder.auth;

import com.eonmux.cadetcoder.net.HttpRequests;
import com.eonmux.cadetcoder.util.Ticker;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;

/**
 * Connects this machine to GitHub Copilot through GitHub's OAuth device-authorization flow (the
 * scheme opencode uses for the {@code github-copilot} provider):
 *
 * <ol>
 *   <li>request a device + user code from GitHub;</li>
 *   <li>the user authorizes the code in a browser;</li>
 *   <li>poll for a GitHub OAuth token, which is stored long-term;</li>
 *   <li>exchange that OAuth token for a short-lived Copilot API token, through
 *       {@link GitHubCopilotAuth}.</li>
 * </ol>
 *
 * <p>Kept apart from {@link GitHubCopilotAuth}, which every AI client holds to keep its token
 * fresh: only a login waits on GitHub for the person, and only that wait needs measuring.</p>
 *
 * <p>Thread-safe: it holds no state of its own between calls.</p>
 */
public final class CopilotDeviceLogin {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    // The OAuth client ID GitHub issued to its own Copilot editor integrations. GitHub has not
    // issued one to CadetCoder, which is why login shows DISCLAIMER first.
    static final String CLIENT_ID        = "Iv1.b507a08c87ecfe98";

    /** What the person is told before the login contacts GitHub. */
    static final String DISCLAIMER =
            "Note: CadetCoder is not affiliated with or endorsed by GitHub. This login uses the "
            + "OAuth client ID of GitHub's own Copilot editor integrations, and GitHub's terms may "
            + "not permit its use by other tools. GitHub could revoke access or restrict your "
            + "account. Use it at your own risk, and prefer a provider that issues API keys if that "
            + "matters to you.";
    static final String DEVICE_CODE_URL  = "https://github.com/login/device/code";
    static final String ACCESS_TOKEN_URL = "https://github.com/login/oauth/access_token";
    static final String SCOPE            = "read:user";

    /** How long each device-flow call waits for the response headers. */
    private static final Duration HEADER_TIMEOUT = Duration.ofSeconds(20);

    /** What GitHub's {@code slow_down} answer adds to the polling interval, per RFC 8628. */
    private static final long SLOW_DOWN_MILLIS = 5000L;

    private final GitHubCopilotAuth auth;
    private final CopilotTransport  transport;
    private final Ticker            ticker;

    /**
     * @param auth      where the OAuth token is stored and exchanged for a Copilot token
     * @param transport where the device-flow requests to GitHub are sent
     * @param ticker    what the device code's life is measured on while the person authorizes it
     */
    public CopilotDeviceLogin(GitHubCopilotAuth auth, CopilotTransport transport, Ticker ticker) {
        this.auth      = Objects.requireNonNull(auth, "auth");
        this.transport = Objects.requireNonNull(transport, "transport");
        this.ticker    = Objects.requireNonNull(ticker, "ticker");
    }

    /** Device-code response fields needed to drive the flow. */
    public static final class DeviceCode {
        private final String deviceCode;
        private final String userCode;
        private final String verificationUri;
        private final int    interval;
        private final int    expiresIn;

        /** @param n GitHub's device-code response */
        private DeviceCode(JsonNode n) {
            this.deviceCode      = text(n, "device_code");
            this.userCode        = text(n, "user_code");
            this.verificationUri = text(n, "verification_uri");
            this.interval        = n.has("interval") ? n.get("interval").asInt() : 5;
            this.expiresIn       = n.has("expires_in") ? n.get("expires_in").asInt() : 900;
        }

        /** @return the code the poll presents, never shown to the person */
        public String deviceCode()      { return deviceCode; }

        /** @return the code the person types in the browser */
        public String userCode()        { return userCode; }

        /** @return where the person types it */
        public String verificationUri() { return verificationUri; }

        /** @return the seconds GitHub asks to wait between polls */
        public int interval()           { return interval; }

        /** @return the seconds until the code expires */
        public int expiresIn()          { return expiresIn; }
    }

    /**
     * Runs the full interactive login: prints the user code + verification URL, waits for
     * authorization, stores the OAuth token, and returns a usable Copilot token.
     *
     * <p>Where the token is to be stored is checked before GitHub is asked, so a path the token
     * cannot be stored at is reported before the person authorizes a device code for nothing.</p>
     *
     * @param out where the person is told what to do
     * @return a usable Copilot token
     * @throws IOException          when GitHub cannot be reached, or the token cannot be stored
     * @throws InterruptedException when the waiting thread is interrupted
     */
    public GitHubCopilotAuth.CopilotToken login(PrintStream out) throws IOException, InterruptedException {
        out.println(DISCLAIMER);
        out.println();
        out.flush();
        auth.requireRoomForOAuthToken();
        DeviceCode device = requestDeviceCode();
        out.println("To connect GitHub Copilot, open: " + device.verificationUri());
        out.println("and enter the code: " + device.userCode());
        out.flush();
        String oauthToken = pollForOAuthToken(device);
        auth.storeOAuthToken(oauthToken);
        return auth.exchangeForCopilotToken(oauthToken);
    }

    /**
     * Step 1: request a device + user code.
     *
     * @return the codes that drive the rest of the flow
     * @throws IOException          when GitHub cannot be reached, or answers in a shape not expected
     * @throws InterruptedException when the waiting thread is interrupted
     */
    DeviceCode requestDeviceCode() throws IOException, InterruptedException {
        String body = "client_id=" + enc(CLIENT_ID) + "&scope=" + enc(SCOPE);
        CopilotTransport.Reply res = transport.send(formPost(DEVICE_CODE_URL, body));
        if (res.status() != 200) {
            throw new IllegalStateException("Device code request failed (status " + res.status() + ")");
        }
        return parseDeviceCode(res.body());
    }

    static DeviceCode parseDeviceCode(String json) throws JsonProcessingException {
        return new DeviceCode(MAPPER.readTree(json));
    }

    /**
     * Step 3: poll until the user authorizes (or the device code expires).
     *
     * @param device the codes from step 1
     * @return the OAuth token
     * @throws IOException          when GitHub cannot be reached, or answers in a shape not expected
     * @throws InterruptedException when the waiting thread is interrupted
     */
    String pollForOAuthToken(DeviceCode device) throws IOException, InterruptedException {
        long     started    = ticker.nanos();
        Duration codeLife   = Duration.ofSeconds(device.expiresIn());
        long     intervalMs = Math.max(1, device.interval()) * 1000L;
        while (ticker.since(started).compareTo(codeLife) < 0) {
            Thread.sleep(intervalMs);
            JsonNode n = MAPPER.readTree(transport.send(tokenPoll(device)).body());
            if (n.hasNonNull("access_token")) {
                return n.get("access_token").asText();
            }
            String error = text(n, "error");
            if ("slow_down".equals(error)) {
                intervalMs += SLOW_DOWN_MILLIS;
            } else if (error != null && !"authorization_pending".equals(error)) {
                throw new IllegalStateException("Copilot authorization failed: " + error);
            }
        }
        throw new IllegalStateException("Copilot device authorization timed out");
    }

    /** One poll for the OAuth token. */
    private static HttpRequest tokenPoll(DeviceCode device) {
        String body = "client_id=" + enc(CLIENT_ID)
                + "&device_code=" + enc(device.deviceCode())
                + "&grant_type=" + enc("urn:ietf:params:oauth:grant-type:device_code");
        return formPost(ACCESS_TOKEN_URL, body);
    }

    /** A form-encoded POST to one of GitHub's device-flow endpoints. */
    private static HttpRequest formPost(String url, String body) {
        return HttpRequests.to(URI.create(url))
                .timeout(HEADER_TIMEOUT)
                .header("Accept", "application/json")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
    }

    private static String text(JsonNode n, String field) {
        return n != null && n.hasNonNull(field) ? n.get(field).asText() : null;
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
