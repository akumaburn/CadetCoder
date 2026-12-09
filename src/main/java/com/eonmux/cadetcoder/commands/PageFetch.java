package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.logging.OperationOutcome;
import com.eonmux.cadetcoder.logging.ProtocolCall;
import com.eonmux.cadetcoder.net.BoundedBody;
import com.eonmux.cadetcoder.net.OutboundAddress;
import com.eonmux.cadetcoder.net.PinnedConnection;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.Ticker;

import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.Charset;
import java.util.function.BooleanSupplier;

/**
 * One {@code webfetch} of one page, following its redirects.
 *
 * <h2>Why redirects are followed by hand</h2>
 *
 * <p>Automatic redirect following would bypass the SSRF gate and let a public host redirect the
 * fetch to a private or metadata address. Every hop is screened by {@link OutboundAddress} and the
 * connection is made to the address that was screened, so a record that flips to a private address
 * between the check and the connect cannot be reached.</p>
 *
 * <h2>Why it asks whether it was taken back so often</h2>
 *
 * <p>A socket read does not respond to {@link Thread#interrupt()}, so a fetch the user stopped would
 * otherwise go on dialling and following redirects for the whole of its timeout. It asks before
 * every hop and before the body is pulled off the socket.</p>
 *
 * <p>Not thread-safe: one instance makes one fetch on one thread.</p>
 */
final class PageFetch {

    /**
     * Hard cap on the response body read into memory, counted in bytes taken from the socket rather
     * than characters produced, so the cut is deterministic whatever the page's charset.
     */
    static final int MAX_CONTENT_BYTES = 1024 * 1024;

    private static final int MAX_REDIRECTS = 5;

    /** The longest a failure's own description may run before it is cut. */
    private static final int MAX_DESCRIPTION = 200;

    private final LoggingCommandSupport log;
    private final BooleanSupplier       takenBack;
    private final int                   timeoutMillis;
    /** What the time a fetch and each hop took is measured on. */
    private final Ticker                ticker;

    /** The connection of the hop in progress, closed whatever way the fetch ends. */
    private HttpURLConnection open;

    /**
     * @param log           where the fetch narrates itself
     * @param takenBack     whether the user has asked for the fetch to stop
     * @param timeoutMillis connect and read timeout for each hop
     * @param ticker        what the time a fetch and each hop took is measured on
     */
    PageFetch(LoggingCommandSupport log, BooleanSupplier takenBack, int timeoutMillis,
              Ticker ticker) {
        this.log           = log;
        this.takenBack     = takenBack;
        this.timeoutMillis = timeoutMillis;
        this.ticker        = ticker;
    }

    /** How a fetch ended. */
    enum Status {
        /** The page was read. */
        FETCHED,
        /** The user asked for the fetch to stop. */
        TAKEN_BACK,
        /** The fetch was refused or the server did not answer with the page. */
        FAILED
    }

    /**
     * A page as it was read.
     *
     * @param url          where it was read from, after any redirects
     * @param content      what it said
     * @param responseCode the status of the final hop
     * @param hopMillis    how long the final hop took to answer
     */
    record Page(String url, String content, int responseCode, long hopMillis) {
    }

    /**
     * What a fetch came to.
     *
     * @param status  how it ended
     * @param failure what to report when it failed, otherwise {@code null}
     * @param page    the page when it was read, otherwise {@code null}
     */
    record Outcome(Status status, String failure, Page page) {

        static final Outcome TAKEN_BACK = new Outcome(Status.TAKEN_BACK, null, null);

        static Outcome failed(String failure) {
            return new Outcome(Status.FAILED, failure, null);
        }

        static Outcome fetched(Page page) {
            return new Outcome(Status.FETCHED, null, page);
        }
    }

    /**
     * Fetches a page.
     *
     * @param address where to start
     * @return what came of it
     * @throws IOException        if a connection cannot be made or the page cannot be read
     * @throws URISyntaxException if the address is not a URI
     */
    Outcome fetch(String address) throws IOException, URISyntaxException {
        long started = ticker.nanos();
        try {
            return followed(new URI(address).toURL(), address, started);
        } finally {
            if (open != null) {
                open.disconnect();
            }
        }
    }

    /** Every hop from {@code start} until a page, a refusal, or the user stopping it. */
    private Outcome followed(URL start, String address, long started) throws IOException {
        URL    url   = start;
        String shown = address;
        for (int redirectsRemaining = MAX_REDIRECTS; ; redirectsRemaining--) {
            if (takenBack.getAsBoolean()) {
                return Outcome.TAKEN_BACK;
            }
            Outcome refused = connect(url);
            if (refused != null) {
                return refused;
            }
            Answer answer = answer(shown);
            if (!PinnedConnection.isRedirect(answer.responseCode())) {
                return read(shown, answer, started);
            }
            String location = leftFor();
            String problem  = redirectProblem(location, redirectsRemaining, shown);
            if (problem != null) {
                return Outcome.failed(problem);
            }
            // Resolved against the current URL; the next turn screens it before connecting.
            url   = new URL(url, location.trim());
            shown = url.toString();
        }
    }

    /**
     * How one hop answered.
     *
     * @param responseCode the status
     * @param millis       how long it took to answer
     */
    private record Answer(int responseCode, long millis) {
    }

    /** Waits for the open hop to answer, and logs the answer. */
    private Answer answer(String shown) throws IOException {
        long hopStarted   = ticker.nanos();
        int  responseCode = open.getResponseCode();
        long hopMillis    = ticker.since(hopStarted).toMillis();
        log.logProtocolOperation(new ProtocolCall("HTTP", shown, "GET"),
                                 OperationOutcome.forHttpStatus(responseCode), hopMillis);
        return new Answer(responseCode, hopMillis);
    }

    /** Closes the hop that answered with a redirect, and says where it pointed. */
    private String leftFor() {
        String location = open.getHeaderField("Location");
        open.disconnect();
        open = null;
        return location;
    }

    /**
     * Opens the connection of one hop, to the address that was screened.
     *
     * @return the refusal to report, or {@code null} when the connection is open
     */
    private Outcome connect(URL url) throws IOException {
        OutboundAddress resolved = OutboundAddress.of(url);
        if (resolved.refusal() != null) {
            log.logErrorQuietly("SSRF validation", resolved.refusal());
            OutputFormatter.printError(resolved.refusal());
            return Outcome.failed("Error: " + resolved.refusal());
        }
        open = PinnedConnection.open(url, resolved.pinned(), timeoutMillis);
        return null;
    }

    /** Why a redirect is not followed, or {@code null} when it is. */
    private String redirectProblem(String location, int redirectsRemaining, String from) {
        if (redirectsRemaining <= 0) {
            log.logError("HTTP redirect", "Too many redirects following: " + from);
            return "Error: too many redirects";
        }
        if (location == null || location.trim().isEmpty()) {
            log.logError("HTTP redirect", "Redirect with no Location header from: " + from);
            return "Error: redirect missing Location header";
        }
        return null;
    }

    /**
     * Reads the body of the final hop.
     *
     * <p>Decoded through the charset Content-Type declares, stopping at {@link #MAX_CONTENT_BYTES}
     * taken from the socket rather than characters produced, so an adversarial server cannot stream
     * unbounded data in whatever encoding it names.</p>
     */
    private Outcome read(String url, Answer answer, long started) throws IOException {
        int responseCode = answer.responseCode();
        if (responseCode != HttpURLConnection.HTTP_OK) {
            log.logError("HTTP request", "HTTP " + responseCode + ": "
                                         + open.getResponseMessage());
            return Outcome.failed("HTTP error code: " + responseCode);
        }
        // Before the body is pulled off the socket, which is the longest single blocking span
        // here -- up to a megabyte from a server setting the pace.
        if (takenBack.getAsBoolean()) {
            return Outcome.TAKEN_BACK;
        }
        StringBuilder content = new StringBuilder();
        Charset       charset = BoundedBody.charsetOf(open.getContentType());
        boolean       truncated;
        try (InputStream rawIn = open.getInputStream()) {
            truncated = BoundedBody.readInto(rawIn, charset, MAX_CONTENT_BYTES, content);
        }
        if (truncated) {
            log.logWarning("Content size limit", "Content truncated at " + MAX_CONTENT_BYTES + " bytes");
            OutputFormatter.printWarning("Content truncated at " + MAX_CONTENT_BYTES + " bytes");
        }
        log.logDataProcessing("Content fetch", "text", content.length(),
                              ticker.since(started).toMillis());
        return Outcome.fetched(new Page(url, content.toString(), responseCode, answer.millis()));
    }

    /**
     * A friendly, bounded one-line description of a fetch failure for the model.
     *
     * <p>The raw exception text can be long, type-prefixed or {@code null}, which is noisy or
     * misleading to the model, and a Java class name tells it nothing it can act on. The full
     * detail belongs in the debug log, which the caller writes.</p>
     *
     * @param failure what went wrong
     * @return one line saying so
     */
    static String describe(Exception failure) {
        if (failure instanceof UnknownHostException) {
            return "the host could not be resolved";
        }
        if (failure instanceof SocketTimeoutException) {
            return "the request timed out";
        }
        if (failure instanceof ConnectException) {
            return "the connection was refused";
        }
        if (failure instanceof MalformedURLException || failure instanceof URISyntaxException) {
            return "the URL is malformed";
        }
        String message = failure.getMessage();
        if (message == null || message.trim().isEmpty()) {
            return "the fetch failed without giving a reason";
        }
        String trimmed = message.trim();
        return trimmed.length() > MAX_DESCRIPTION ? trimmed.substring(0, MAX_DESCRIPTION) + "..." : trimmed;
    }
}
