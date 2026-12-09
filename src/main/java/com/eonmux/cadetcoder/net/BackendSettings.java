package com.eonmux.cadetcoder.net;

import java.net.http.HttpClient;
import java.time.Clock;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Everything a connector-built backend is told about the provider it speaks to: the model, where
 * the provider lives, how to authenticate, what every request must carry, and what the layer above
 * knows about the prompts it sends.
 *
 * <p>One value rather than a constructor argument each, because the four connector backends take
 * overlapping subsets of the same facts and a connector decides which backend to build only once
 * it has assembled them. Each backend reads the part that applies to its wire and ignores the
 * rest: only the OpenAI-compatible wire sends query parameters, only Bedrock signs with a region
 * and AWS credentials.</p>
 *
 * <p>Immutable: the maps are ordered, read-only copies, kept in the order they were given because
 * headers and query parameters are sent in it. Thread-safe as long as the credential source is,
 * which every backend's concurrent requests already require; the client and the clock are both
 * safe to share between threads.</p>
 */
public final class BackendSettings {

    private final String                     model;
    private final String                     baseUrl;
    private final String                     apiKey;
    private final Supplier<String>           apiKeySource;
    private final AuthScheme                 authScheme;
    private final Map<String, String>        headers;
    private final Map<String, Object>        body;
    private final Map<String, String>        queryParams;
    private final String                     region;
    private final AwsSigV4Signer.Credentials awsCredentials;
    private final String                     providerId;
    private final WireKnowledge              wire;
    private final HttpClient                 transport;
    private final Clock                      clock;

    private BackendSettings(Builder spec) {
        this.model          = spec.model;
        this.baseUrl        = spec.baseUrl;
        this.apiKey         = spec.apiKey;
        this.apiKeySource   = spec.apiKeySource;
        this.authScheme     = spec.authScheme;
        this.headers        = orderedCopy(spec.headers);
        this.body           = orderedCopy(spec.body);
        this.queryParams    = orderedCopy(spec.queryParams);
        this.region         = spec.region;
        this.awsCredentials = spec.awsCredentials;
        this.providerId     = spec.providerId;
        this.wire           = spec.wire;
        this.transport      = spec.transport;
        this.clock          = spec.clock;
    }

    /**
     * Starts describing a backend for one model.
     *
     * @param model the model every request names, may be null
     * @return a builder whose remaining properties default to none, and whose wire knows nothing
     */
    public static Builder builder(String model) {
        return new Builder(model);
    }

    /** @return the model every request names, may be null */
    public String model() {
        return model;
    }

    /** @return the provider's base URL as configured, or {@code null} for the backend's own default */
    public String baseUrl() {
        return baseUrl;
    }

    /**
     * The credential as it stands at construction.
     *
     * <p>What a backend decides its availability on. A credential that moves during a run is sent
     * from {@link #credentialSource()} instead.</p>
     *
     * @return the credential, or {@code null} when there is none
     */
    public String apiKey() {
        return apiKey;
    }

    /**
     * Where to read the credential for each request.
     *
     * @return the source the connector gave, or one that always answers {@link #apiKey()} when the
     *         credential is fixed
     */
    public Supplier<String> credentialSource() {
        if (apiKeySource != null) {
            return apiKeySource;
        }
        String fixed = apiKey;
        return () -> fixed;
    }

    /**
     * How the credential is carried.
     *
     * @param fallback the scheme of the vendor whose API the backend speaks
     * @return the connector's scheme, or {@code fallback} when it named none
     */
    public AuthScheme authSchemeOr(AuthScheme fallback) {
        return authScheme != null ? authScheme : fallback;
    }

    /** @return headers the connector requires on every request, in order; empty when none */
    public Map<String, String> headers() {
        return headers;
    }

    /** @return request-body fields the connector requires on every request; empty when none */
    public Map<String, Object> body() {
        return body;
    }

    /** @return query parameters the connector requires on every URL, in order; empty when none */
    public Map<String, String> queryParams() {
        return queryParams;
    }

    /** @return the AWS region a Bedrock request is signed for, or {@code null} for the default */
    public String region() {
        return region;
    }

    /** @return the AWS credentials a Bedrock request is signed with, or {@code null} for none */
    public AwsSigV4Signer.Credentials awsCredentials() {
        return awsCredentials;
    }

    /**
     * The provider this backend speaks to, as failure messages and the prompt cache policy name it.
     *
     * @param fallback what the backend calls its provider when the connector named none
     * @return the connector id, or {@code fallback} when it is null or blank
     */
    public String providerIdOr(String fallback) {
        return providerId != null && !providerId.isBlank() ? providerId : fallback;
    }

    /** @return what the wire is told about the prompts it carries and the models it asks */
    public WireKnowledge wire() {
        return wire;
    }

    /**
     * What the backend reaches its provider through.
     *
     * @return the client given, or the one every backend shares when none was; and the clock
     *         given
     */
    public BackendLink link() {
        return new BackendLink(transport != null ? transport : AbstractLLMBackend.sharedTransport(),
                               clock);
    }

    /** A read-only copy that keeps the caller's order. */
    private static <V> Map<String, V> orderedCopy(Map<String, V> entries) {
        return entries == null || entries.isEmpty()
               ? Map.of()
               : Collections.unmodifiableMap(new LinkedHashMap<>(entries));
    }

    /**
     * The settings of one backend, set one at a time.
     *
     * <p>Every property but the model and the clock is optional and defaults to none; the wire
     * defaults to {@link WireKnowledge#none()} and the client to the backend's own. The clock has
     * no default: a backend reads it to sign a request and to judge a provider's stated retry
     * date, and the run's clock is the only one those may be read from.</p>
     *
     * <p>Not thread-safe; a builder is meant to be used by the thread that created it.</p>
     */
    public static final class Builder {

        private final String               model;
        private String                     baseUrl;
        private String                     apiKey;
        private Supplier<String>           apiKeySource;
        private AuthScheme                 authScheme;
        private Map<String, String>        headers;
        private Map<String, Object>        body;
        private Map<String, String>        queryParams;
        private String                     region;
        private AwsSigV4Signer.Credentials awsCredentials;
        private String                     providerId;
        private WireKnowledge              wire = WireKnowledge.none();
        private HttpClient                 transport;
        private Clock                      clock;

        private Builder(String model) {
            this.model = model;
        }

        /**
         * @param url the provider's base URL; {@code null} or blank for the backend's own default
         * @return this builder
         */
        public Builder baseUrl(String url) {
            this.baseUrl = url;
            return this;
        }

        /**
         * @param key the credential; {@code null} when the scheme needs none or the request is
         *            signed another way
         * @return this builder
         */
        public Builder apiKey(String key) {
            this.apiKey = key;
            return this;
        }

        /**
         * Has the credential re-read for every request.
         *
         * <p>For a provider whose credential expires during a run, such as the GitHub Copilot
         * token; see {@code ConnectorRequests}. Read by the OpenAI-compatible wire, which is the one
         * such a provider speaks; the other wires send the key given to {@link #apiKey(String)},
         * which is also what every wire judges its availability on.</p>
         *
         * @param source where to read the credential; {@code null} keeps it fixed
         * @return this builder
         */
        public Builder apiKeySource(Supplier<String> source) {
            this.apiKeySource = source;
            return this;
        }

        /**
         * @param scheme how the credential is carried; {@code null} for the vendor's own scheme
         * @return this builder
         */
        public Builder authScheme(AuthScheme scheme) {
            this.authScheme = scheme;
            return this;
        }

        /**
         * @param required headers the connector requires on every request, in the order to send
         *                 them; may be null
         * @return this builder
         */
        public Builder headers(Map<String, String> required) {
            this.headers = required;
            return this;
        }

        /**
         * @param required body fields the connector requires on every request, merged after the
         *                 fields the backend builds; may be null
         * @return this builder
         */
        public Builder body(Map<String, Object> required) {
            this.body = required;
            return this;
        }

        /**
         * @param required query parameters the connector requires on every URL, in the order to
         *                 send them; may be null
         * @return this builder
         */
        public Builder queryParams(Map<String, String> required) {
            this.queryParams = required;
            return this;
        }

        /**
         * @param awsRegion the AWS region a Bedrock request is signed for; blank for the default
         * @return this builder
         */
        public Builder region(String awsRegion) {
            this.region = awsRegion;
            return this;
        }

        /**
         * @param credentials AWS credentials a Bedrock request is signed with when no bearer key
         *                    is given; may be null
         * @return this builder
         */
        public Builder awsCredentials(AwsSigV4Signer.Credentials credentials) {
            this.awsCredentials = credentials;
            return this;
        }

        /**
         * @param id the connector the backend serves; null or blank leaves the backend's own name
         * @return this builder
         */
        public Builder providerId(String id) {
            this.providerId = id;
            return this;
        }

        /**
         * @param knowledge what the wire is told about the prompts and models it carries
         * @return this builder
         */
        public Builder wire(WireKnowledge knowledge) {
            this.wire = Objects.requireNonNull(knowledge, "knowledge");
            return this;
        }

        /**
         * @param client the client every request is sent on, in place of the one every backend
         *               shares; for something other than the provider to answer them
         * @return this builder
         */
        public Builder transport(HttpClient client) {
            this.transport = Objects.requireNonNull(client, "client");
            return this;
        }

        /**
         * @param clock the time the backend reads; see {@link BackendLink#clock()}
         * @return this builder
         */
        public Builder clock(Clock clock) {
            this.clock = Objects.requireNonNull(clock, "clock");
            return this;
        }

        /**
         * @return the settings described
         * @throws IllegalStateException when no clock was given
         */
        public BackendSettings build() {
            if (clock == null) {
                throw new IllegalStateException("The settings of the backend for " + model
                                                + " were given no clock to read the time from");
            }
            return new BackendSettings(this);
        }
    }
}
