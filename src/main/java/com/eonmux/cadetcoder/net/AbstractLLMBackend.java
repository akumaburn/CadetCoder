package com.eonmux.cadetcoder.net;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.function.Supplier;

/**
 * Abstract base class for LLM backends providing common functionality: a shared, connect-timed-out
 * {@link HttpClient} and the retry loop every backend sends its requests through.
 *
 * <p>A backend is safe to use from several threads once constructed: its identity and the client
 * it sends on are fixed, and each request is sent and waited on by the thread that makes it.</p>
 */
public abstract class AbstractLLMBackend implements LLMBackend {

    /** Connect timeout for every provider call; without one a black-holed endpoint hangs forever. */
    public static final  String CONNECT_TIMEOUT_PROPERTY        = "cadet.llm.connectTimeoutSeconds";
    public static final  int    DEFAULT_CONNECT_TIMEOUT_SECONDS = 10;
    private static final int    MAX_CONNECT_TIMEOUT_SECONDS     = 300;

    /**
     * Deadline for the whole exchange, body included.
     *
     * <p>This exists because {@link HttpRequest#timeout(Duration)} does not cover what its name
     * suggests. Measured against a server that sends headers promptly and then dribbles the body:
     * a two-second request timeout let a six-second body through untouched. The request timeout
     * bounds the wait for response HEADERS only.</p>
     *
     * <p>That split is right for a completion — time-to-first-byte is predictable, while generation
     * time scales with the answer and should not be capped at some arbitrary figure — but it leaves
     * a hole. Once headers arrive, a body that stops mid-flight without the connection closing
     * blocks forever: no timeout fires, no retry runs, and the run simply freezes. This deadline is
     * the backstop for that, so it is set far above any real generation rather than as a latency
     * budget.</p>
     */
    public static final  String RESPONSE_DEADLINE_PROPERTY        = "cadet.llm.responseDeadlineSeconds";
    public static final  int    DEFAULT_RESPONSE_DEADLINE_SECONDS = 600;
    private static final int    MAX_RESPONSE_DEADLINE_SECONDS     = 3600;

    /**
     * One client for the whole process. {@link HttpClient} is thread-safe and owns a connection pool
     * and selector thread, so building one per request threw away keep-alive connections and leaked
     * threads.
     */
    private static final HttpClient SHARED_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(boundedSeconds(CONNECT_TIMEOUT_PROPERTY,
                                                              DEFAULT_CONNECT_TIMEOUT_SECONDS,
                                                              MAX_CONNECT_TIMEOUT_SECONDS)))
            .build();

    private final String modelName;
    private final String apiEndpoint;

    /** Label identifying the provider in failure messages; see {@link #providerId()}. */
    private final String providerId;

    /** What requests are sent on, and the time this backend reads. */
    private final BackendLink link;

    /**
     * @param modelName   the model every request names, may be null
     * @param apiEndpoint the base URL every request goes to, may be null
     * @param providerId  the provider this backend speaks to
     *
     *                    <p>A backend bound to one provider names it; a backend built by a
     *                    connector is given the connector id, so a failure says "provider
     *                    'openrouter'" rather than "provider 'openrouter.ai'". Null or blank
     *                    leaves the endpoint host, which is all a backend knows about itself
     *                    without one.</p>
     * @param link        the client every request is sent on, {@link #sharedTransport()} unless
     *                    something else is to answer them, and the clock the backend reads
     * @throws IllegalArgumentException when there is no client to send on
     */
    protected AbstractLLMBackend(String modelName, String apiEndpoint, String providerId,
                                 BackendLink link) {
        if (link == null) {
            throw new IllegalArgumentException("a backend needs a client to send on");
        }
        this.modelName   = modelName;
        this.apiEndpoint = apiEndpoint;
        this.link        = link;
        this.providerId  = providerId != null && !providerId.isBlank() ? providerId : hostOf(apiEndpoint);
    }

    /**
     * The client every provider call in this process is sent on, unless another is given.
     *
     * @return the one shared client; see the field it is kept in for why there is only one
     */
    public static HttpClient sharedTransport() {
        return SHARED_CLIENT;
    }

    @Override
    public String getModelName() {
        return modelName;
    }

    @Override
    public final String getApiEndpoint() {
        return apiEndpoint;
    }

    /**
     * Label identifying the provider in failure messages and logs: the id given at construction,
     * or the endpoint host when none was.
     *
     * @return the label, never null
     */
    protected final String providerId() {
        return providerId;
    }

    /**
     * The client requests are sent on.
     *
     * @return the client this backend was given
     */
    final HttpClient transport() {
        return link.client();
    }

    /**
     * The time this backend reads.
     *
     * @return the clock this backend was given
     */
    protected final Clock clock() {
        return link.clock();
    }

    /**
     * Sends a request, retrying transient failures with jittered exponential backoff.
     *
     * <p>Returns the response for any status the policy considers terminal — including a non-200 one
     * — so the calling backend keeps its own response logging and maps the failure itself through
     * {@link LLMErrorMapper}. See {@link RequestAttempts} for the failures thrown instead.</p>
     *
     * @param request the request to send; it is immutable and safe to resend
     * @return the provider's response, never null
     * @throws LLMTransportException when the endpoint could not be reached, or answered without a
     *                               usable completion, on every attempt
     */
    protected HttpResponse<String> sendWithRetry(HttpRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("request must not be null");
        }
        return sendWithRetry(() -> request);
    }

    /**
     * The same, for a request that cannot simply be sent again.
     *
     * <p>A signature is computed over the moment it was made as well as over the payload. AWS
     * refuses one more than a few minutes old, and the backoff between attempts is measured in
     * exactly those minutes -- so a request signed once and resent was rejected for being stale,
     * and the rejection is not retryable, which turned every transient Bedrock failure into a
     * hard authentication error. Asking for the request again per attempt is what lets the
     * backend re-sign it.</p>
     *
     * @param nextAttempt builds the request to send; called once per attempt, never null
     * @return the provider's response, never null
     * @throws LLMTransportException when the endpoint could not be reached, or answered without a
     *                               usable completion, on every attempt
     */
    protected HttpResponse<String> sendWithRetry(Supplier<HttpRequest> nextAttempt) {
        return new RequestAttempts(this::sendOnce, exchange(), RetryPolicy.fromSystemProperties(),
                                   link.clock()).send(nextAttempt);
    }

    /**
     * Waits before the next attempt at a request this backend sends by itself, ending the wait at
     * once when the user stops the run.
     *
     * @param delayMillis how long to wait
     * @param endpoint    the address the request goes to
     * @throws LLMException of kind {@link LLMException.Kind#STOPPED} when a stop arrives first
     */
    protected final void pauseBeforeRetry(long delayMillis, String endpoint) {
        RetryPause.pause(delayMillis, exchange().at(endpoint));
    }

    /** @return who this backend asks, for which model, at its base address */
    private ProviderExchange exchange() {
        return ProviderExchange.to(providerId(), modelName, apiEndpoint);
    }

    /**
     * Sends one attempt, bounded by {@link #RESPONSE_DEADLINE_PROPERTY}.
     *
     * <p>Delegates to {@link BoundedHttp}, which is where the reason for not using the synchronous
     * {@code send} is recorded: it offers no way to stop waiting on a stalled body.</p>
     *
     * @throws IOException          on transport failure, or when the deadline expires
     * @throws InterruptedException when the caller is interrupted
     */
    private HttpResponse<String> sendOnce(HttpRequest request) throws IOException, InterruptedException {
        return BoundedHttp.send(link.client(), request, responseDeadlineSeconds());
    }

    /** @return the whole-exchange deadline in seconds, from the system property or the default */
    protected static int responseDeadlineSeconds() {
        return boundedSeconds(RESPONSE_DEADLINE_PROPERTY, DEFAULT_RESPONSE_DEADLINE_SECONDS,
                              MAX_RESPONSE_DEADLINE_SECONDS);
    }

    /**
     * A number of seconds from a system property, kept to a sane range.
     *
     * @param property the property to read
     * @param fallback what to use when it is unset, unparseable, or out of range
     * @param maximum  the largest value honoured; the smallest is one
     * @return the seconds to use
     */
    private static int boundedSeconds(String property, int fallback, int maximum) {
        String configured = System.getProperty(property);
        if (configured == null) {
            return fallback;
        }
        try {
            int value = Integer.parseInt(configured.trim());
            return value >= 1 && value <= maximum ? value : fallback;
        } catch (NumberFormatException notANumber) {
            return fallback;
        }
    }

    /**
     * Extracts a readable host label from a URL, falling back to the raw value.
     *
     * @param url the URL, may be null
     * @return its host, the URL itself when it has none, or {@code unknown} when there is no URL
     */
    protected static String hostOf(String url) {
        if (url == null || url.isBlank()) {
            return LLMException.UNKNOWN_PROVIDER;
        }
        try {
            URI uri = URI.create(url);
            return uri.getHost() != null ? uri.getHost() : url;
        } catch (IllegalArgumentException notAUri) {
            return url;
        }
    }
}
