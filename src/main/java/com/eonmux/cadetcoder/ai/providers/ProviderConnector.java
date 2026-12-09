package com.eonmux.cadetcoder.ai.providers;

import com.eonmux.cadetcoder.build.BuildInfo;
import com.eonmux.cadetcoder.net.AmazonBedrockBackend;
import com.eonmux.cadetcoder.net.AnthropicBackend;
import com.eonmux.cadetcoder.net.AuthScheme;
import com.eonmux.cadetcoder.net.AwsSigV4Signer;
import com.eonmux.cadetcoder.net.BackendSettings;
import com.eonmux.cadetcoder.net.GoogleGenerativeAIBackend;
import com.eonmux.cadetcoder.net.LLMBackend;
import com.eonmux.cadetcoder.net.OpenAICompatibleBackend;
import com.eonmux.cadetcoder.net.WireKnowledge;

import java.time.Clock;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * A connector definition: provider identity, credential sources, default endpoint, auth
 * scheme, wire protocol, and the logic to construct a runtime {@link LLMBackend}. This is
 * the Java equivalent of an opencode provider module in {@code packages/llm/src/providers}.
 *
 * <p>Immutable: every {@code with...} method returns a copy.</p>
 */
public final class ProviderConnector {

    private final String              id;
    private final String              displayName;
    private final List<String>        env;
    private final String              defaultBaseUrl; // may be null when constructed from options
    private final AuthScheme          authScheme;
    private final ConnectorProtocol   protocol;
    private final ModelWire           wire;
    private final Map<String, String> staticHeaders;
    private final DataRetentionControl retention;
    private final boolean             modelsListedLive;
    private final List<String>        relatedCatalogIds;
    private final SessionHeaders      sessionHeaders;
    private final Map<ConnectorProtocol, String> protocolBaseUrls;
    private final WireKnowledge       wireKnowledge;
    /**
     * The time every backend this connector builds reads; see {@link #onClock(Clock)}. Absent
     * until one is given, and a backend is not built without it.
     */
    private final Clock               clock;

    private ProviderConnector(Builder spec) {
        this.id                 = spec.id;
        this.displayName        = spec.displayName;
        this.env                = spec.env != null ? List.copyOf(spec.env) : List.of();
        this.defaultBaseUrl     = spec.defaultBaseUrl;
        this.authScheme         = spec.authScheme;
        this.protocol           = spec.protocol;
        this.wire               = spec.wire != null ? spec.wire : ModelWire.always(spec.protocol);
        this.staticHeaders      = spec.staticHeaders != null
                                  ? Collections.unmodifiableMap(new LinkedHashMap<>(spec.staticHeaders))
                                  : Map.of();
        this.retention          = spec.retention != null ? spec.retention : DataRetentionControl.none();
        this.modelsListedLive   = spec.modelsListedLive;
        this.relatedCatalogIds  = spec.relatedCatalogIds != null ? List.copyOf(spec.relatedCatalogIds) : List.of();
        this.sessionHeaders     = spec.sessionHeaders;
        this.protocolBaseUrls   = spec.protocolBaseUrls != null ? Map.copyOf(spec.protocolBaseUrls) : Map.of();
        this.wireKnowledge      = spec.wireKnowledge;
        this.clock              = spec.clock;
    }

    /**
     * Starts describing a connector.
     *
     * @param id          the connector id, as configuration and failure messages name it
     * @param displayName the name a listing shows
     * @return a builder whose remaining properties default to none
     */
    public static Builder builder(String id, String displayName) {
        return new Builder(id, displayName);
    }

    /**
     * The properties of a connector, set one at a time.
     *
     * <p>Every property but the id and name is optional: a connector with no credential variables,
     * no default endpoint, no fixed headers and no retention control is a supported configuration,
     * and each defaults to none.</p>
     *
     * <p>Not thread-safe; a builder is meant to be used by the thread that created it.</p>
     */
    public static final class Builder {

        private final String               id;
        private final String               displayName;
        private List<String>               env;
        private String                     defaultBaseUrl;
        private AuthScheme                 authScheme;
        private ConnectorProtocol          protocol;
        private Map<String, String>        staticHeaders;
        private ModelWire                  wire;
        private DataRetentionControl       retention;
        private boolean                    modelsListedLive;
        private List<String>               relatedCatalogIds;
        private SessionHeaders             sessionHeaders = SessionHeaders.NONE;
        private Map<ConnectorProtocol, String> protocolBaseUrls;
        private WireKnowledge              wireKnowledge = WireKnowledge.none();
        private Clock                      clock;

        private Builder(String id, String displayName) {
            this.id          = id;
            this.displayName = displayName;
        }

        private Builder(ProviderConnector source) {
            this(source.id, source.displayName);
            this.env                = source.env;
            this.defaultBaseUrl     = source.defaultBaseUrl;
            this.authScheme         = source.authScheme;
            this.protocol           = source.protocol;
            this.staticHeaders      = source.staticHeaders;
            this.wire               = source.wire;
            this.retention          = source.retention;
            this.modelsListedLive   = source.modelsListedLive;
            this.relatedCatalogIds  = source.relatedCatalogIds;
            this.sessionHeaders     = source.sessionHeaders;
            this.protocolBaseUrls   = source.protocolBaseUrls;
            this.wireKnowledge      = source.wireKnowledge;
            this.clock              = source.clock;
        }

        /**
         * @param names the environment variables a credential is read from, in the order to try them
         * @return this builder
         */
        public Builder env(List<String> names) {
            this.env = names;
            return this;
        }

        /**
         * @param baseUrl the endpoint to call unless an option or the protocol names another;
         *                {@code null} when it is built from the provider's options
         * @return this builder
         */
        public Builder baseUrl(String baseUrl) {
            this.defaultBaseUrl = baseUrl;
            return this;
        }

        /**
         * @param scheme how the credential is put on a request
         * @return this builder
         */
        public Builder auth(AuthScheme scheme) {
            this.authScheme = scheme;
            return this;
        }

        /**
         * @param spoken the protocol this connector speaks by default, and the one reported to
         *               anything asking what it is
         * @return this builder
         */
        public Builder protocol(ConnectorProtocol spoken) {
            this.protocol = spoken;
            return this;
        }

        /**
         * @param headers headers every completion from this connector carries
         * @return this builder
         */
        public Builder headers(Map<String, String> headers) {
            this.staticHeaders = headers;
            return this;
        }

        /**
         * @param perModel which protocol a particular model needs, for a gateway whose models do not
         *                 all answer on one; unset for the usual case of a provider that speaks the
         *                 {@link #protocol} for everything it offers
         * @return this builder
         */
        public Builder wire(ModelWire perModel) {
            this.wire = perModel;
            return this;
        }

        /**
         * @param control what this provider can be asked about keeping the request, and how to ask;
         *                unset for a provider that offers no such control
         * @return this builder
         */
        public Builder retention(DataRetentionControl control) {
            this.retention = control;
            return this;
        }

        private Builder listedLive(List<String> related) {
            this.modelsListedLive  = true;
            this.relatedCatalogIds = related;
            return this;
        }

        private Builder sessionHeaders(List<String> headerNames) {
            this.sessionHeaders = sessionHeaders.named(headerNames);
            return this;
        }

        private Builder protocolBaseUrls(Map<ConnectorProtocol, String> baseUrls) {
            this.protocolBaseUrls = baseUrls;
            return this;
        }

        private Builder sessionId(Supplier<String> id) {
            this.sessionHeaders = sessionHeaders.in(id);
            return this;
        }

        private Builder clock(Clock time) {
            this.clock = time;
            return this;
        }

        private Builder wireKnowledge(WireKnowledge knowledge) {
            this.wireKnowledge = knowledge;
            return this;
        }

        /** @return the connector described */
        public ProviderConnector build() {
            return new ProviderConnector(this);
        }
    }

    /**
     * This connector, taking its model ids from the provider's own {@code /models}.
     *
     * <h2>Why the catalog is not enough for some providers</h2>
     *
     * <p>The catalog lists what a provider offers in general. A provider whose offer depends on the
     * account -- a subscription plan that covers some models and not others -- is the only authority
     * on what one key may call, and the catalog falls behind it as models are added. A plan can
     * include a model that the catalog's entry for the plan does not name, and a list taken from
     * the catalog then leaves out a model the user pays for.</p>
     *
     * <p>The provider's list names models and nothing more, so each one is still described from the
     * catalog: from this connector's own entry, or from a related entry that publishes the same model
     * -- the plan's models are the platform's models, and the platform's entry names them.</p>
     *
     * @param related catalog ids whose entries describe the same models, in the order to ask them
     * @return a copy of this connector that lists its models live
     */
    public ProviderConnector listingModelsLive(List<String> related) {
        return new Builder(this).listedLive(related).build();
    }

    /**
     * This connector, deciding which protocol to speak per model with the given wire.
     *
     * <p>For a gateway whose models do not all answer on one: the wire names the protocol for
     * each model id, and {@link #withProtocolBaseUrls(Map)} can name the endpoint per protocol
     * when they are not all served at one root. See {@link OpencodeGatewayWire} for the case that
     * needs both.</p>
     *
     * @param wire the per-model protocol choice
     * @return a copy of this connector speaking through the wire
     */
    public ProviderConnector withModelWire(ModelWire wire) {
        return new Builder(this).wire(wire).build();
    }

    /**
     * This connector, carrying the conversation's session id on every completion under each of the
     * named headers.
     *
     * <h2>Why a gateway would ask</h2>
     *
     * <p>OpenCode's gateways route by conversation and prime their prompt cache along the same
     * line: a client that sends a stable identifier per conversation gets its requests kept
     * together, and one that does not is refused outright with {@code MissingSessionID}. The
     * headers are not static properties of the connector -- their value is the id of the
     * conversation the request belongs to -- so they are merged at backend build time, from the
     * session this process is running, rather than filed beside the connector's fixed headers.</p>
     *
     * <h2>Why there is more than one name</h2>
     *
     * <p>OpenCode's own client sends the same conversation id under four names -- {@code
     * x-opencode-session}, {@code x-opencode-session-id}, {@code x-session-affinity} and {@code
     * X-Session-Id} -- distinguished in its data model (its own session id, the subagent parent's
     * id, and the cache affinity) but carrying one value for a client with a single conversation
     * per run, as this tool has. Sending all four is what its gateway is tested against.</p>
     *
     * @param headerNames the headers to carry the session id in, as {@code x-opencode-session}
     * @return a copy of this connector that sends the headers
     */
    public ProviderConnector withSessionHeaders(List<String> headerNames) {
        return new Builder(this).sessionHeaders(headerNames).build();
    }

    /**
     * This connector, sending the id of the conversation its requests belong to under each of its
     * session headers; see {@link #withSessionHeaders(List)}.
     *
     * <p>The id is read each time a backend is built or a listing is asked for. A backend keeps the
     * id it was built with for every request it sends, so its completions name the session that
     * was current when it was built until the client is chosen again; a listing asked for after
     * the person started a new session names the new one.</p>
     *
     * @param id the id of the run's session
     * @return a copy of this connector in that session
     */
    public ProviderConnector inSession(Supplier<String> id) {
        return new Builder(this).sessionId(Objects.requireNonNull(id, "id")).build();
    }

    /**
     * This connector, telling every backend it builds what the layer above knows about the prompts
     * it sends and the models it asks.
     *
     * <p>A wire places a cache marker where the system prompt's shared opening ends, and one that
     * cannot be told "no limit" sends the model's published output ceiling; neither is something
     * the connector or the wire can work out alone. A connector without it builds wires that know
     * nothing: {@link WireKnowledge#none()}.</p>
     *
     * @param wire what the backends are told
     * @return a copy of this connector that tells them
     */
    public ProviderConnector withWire(WireKnowledge wire) {
        return new Builder(this).wireKnowledge(Objects.requireNonNull(wire, "wire")).build();
    }

    /**
     * This connector, building backends that read the time from the given clock: the moment a
     * Bedrock request is signed at, and the moment a provider's request to wait until a stated
     * date is measured from. A connector without one builds no backend.
     *
     * @param clock the time the backends read
     * @return a copy of this connector whose backends read it
     */
    public ProviderConnector onClock(Clock clock) {
        return new Builder(this).clock(Objects.requireNonNull(clock, "clock")).build();
    }

    /**
     * The session headers with their value.
     *
     * @return each name {@link #getSessionHeaderNames()} lists, carrying the session's id; empty
     *         when this connector asks for none
     * @throws IllegalStateException when it asks for some and was put in no session
     */
    public Map<String, String> sessionHeaders() {
        return sessionHeaders.values(id);
    }

    /** As {@link #withSessionHeaders(List)}, for a connector that asks for one. */
    public ProviderConnector withSessionHeader(String headerName) {
        return headerName == null ? this : withSessionHeaders(List.of(headerName));
    }

    /**
     * This connector, answering on a different endpoint per protocol.
     *
     * <h2>Why a gateway would split its hosts</h2>
     *
     * <p>OpenCode's gateways partition their models by protocol across distinct paths: the Claude
     * families answer on an Anthropic Messages endpoint, the Gemini families on a Google
     * endpoint, and the rest on an OpenAI-compatible one. Each model answers on exactly one of
     * them, so a connector serving more than one protocol needs a base URL per protocol, not one
     * URL for everything. A model whose protocol has no entry here, and every connector without
     * this map, uses {@link #getDefaultBaseUrl()}.</p>
     *
     * @param baseUrls the endpoint to call per protocol
     * @return a copy of this connector with the per-protocol endpoints
     */
    public ProviderConnector withProtocolBaseUrls(Map<ConnectorProtocol, String> baseUrls) {
        return new Builder(this).protocolBaseUrls(baseUrls).build();
    }

    /**
     * The endpoint to call when speaking a particular protocol, when that differs from the
     * connector's default.
     *
     * @param protocol the protocol about to be spoken
     * @return the base URL for it, or {@code null} for the connector's default
     */
    public String baseUrlFor(ConnectorProtocol protocol) {
        return protocolBaseUrls.get(protocol);
    }

    /**
     * @return the headers that carry the conversation's session id on every completion; empty
     *         when this connector asks for none
     */
    public List<String> getSessionHeaderNames() {
        return sessionHeaders.names();
    }

    /**
     * Whether the provider's own {@code /models} decides which models this connector offers.
     *
     * @return {@code true} when it does; {@code false} when the catalog does
     */
    public boolean listsModelsLive() {
        return modelsListedLive;
    }

    /**
     * Catalog ids whose entries describe this connector's models, beyond its own.
     *
     * @return the ids, in the order to ask them; empty for nearly every connector
     */
    public List<String> getRelatedCatalogIds() {
        return relatedCatalogIds;
    }

    /** What this provider can be asked about keeping the request, and how to ask it. */
    public DataRetentionControl retentionControl() {
        return retention;
    }

    /** Whether this provider offers any control over keeping the request. */
    public boolean supportsZeroDataRetention() {
        return retention.isAvailable();
    }

    /**
     * How this connector's wire reads in a listing.
     *
     * <p>A connector that chooses per model cannot honestly be described by one protocol name, and
     * the connector table is where someone looks to find out what a provider speaks. Printing only
     * the default told a reader of the table that every Command Code model answers on Chat
     * Completions, which is the belief the gateway refuses at the first Claude request.</p>
     *
     * @return the protocol, or all of them when the models are split between several
     */
    public String protocolLabel() {
        Set<ConnectorProtocol> spoken = wire.protocols();
        if (spoken.size() <= 1) {
            return String.valueOf(protocol);
        }
        return spoken.stream().map(String::valueOf).collect(Collectors.joining("/"));
    }

    /**
     * The protocol to speak for one particular model.
     *
     * <p>The same as {@link #getProtocol()} for every provider that speaks one protocol, which is
     * nearly all of them. {@link ModelWire} records why a gateway can be the exception.</p>
     *
     * @param model the model id about to be called
     * @return the protocol its request must be shaped as
     */
    public ConnectorProtocol protocolFor(String model) {
        return wire.forModel(model);
    }

    public String getId()                  { return id; }
    public String getDisplayName()         { return displayName; }
    public List<String> getEnv()           { return env; }
    public String getDefaultBaseUrl()      { return defaultBaseUrl; }
    public AuthScheme getAuthScheme()      { return authScheme; }
    public ConnectorProtocol getProtocol() { return protocol; }
    public Map<String, String> getStaticHeaders() { return staticHeaders; }

    /**
     * Builds a backend for a model of this provider with a fixed credential, asking it not to retain
     * the request.
     *
     * @param model   the model id
     * @param apiKey  the resolved credential (bearer/api-key/copilot token), may be null for NONE/SigV4
     * @param options per-provider options (baseURL, region, resourceName, apiVersion, accountId, gatewayId)
     * @return the backend
     * @throws NullPointerException when this connector was given no clock
     */
    public LLMBackend createBackend(String model, String apiKey, Map<String, String> options) {
        return createBackend(model, ProviderCredential.fixed(apiKey), options,
                             RetentionPreference.ASK_NOT_TO_RETAIN);
    }

    /**
     * Builds a backend, saying whether the provider should be asked not to retain the request.
     *
     * <p>The preference is passed in rather than read here: it is a setting of the user's, and the
     * caller assembling the request is where the rest of that configuration is already resolved.
     * The preference-less form asks for retention to be refused, because that is the answer that
     * cannot quietly cost a user something they did not choose.</p>
     *
     * <p>The protocol decides the endpoint, not the other way round: a gateway whose models are
     * partitioned by protocol calls each family on its own path, so the base is resolved after the
     * wire has spoken. An option the user set wins over everything.</p>
     *
     * <p>Every wire is given the connector's id, so a failure names the provider the user
     * configured rather than the host it lives on. The Anthropic and Google wires are given the
     * auth scheme and the headers too: they serve gateways as well as the vendors themselves, and
     * a gateway reselling {@code claude-*} or Gemini reads the credential the way the rest of its
     * API does, with the same session identification riding along. The vendors' own connectors
     * send no extra headers, and the map is empty for them.</p>
     *
     * @param model      the model id
     * @param credential the resolved credential, whose key may be null for NONE/SigV4, and where to
     *                   re-read it per request when it expires during a run
     * @param options    per-provider options
     * @param preference whether to ask this provider not to retain the request; ignored by a
     *                   provider that offers no such promise
     * @return the backend
     * @throws NullPointerException when this connector was given no clock; see {@link #onClock}
     */
    public LLMBackend createBackend(String model, ProviderCredential credential,
                                    Map<String, String> options, RetentionPreference preference) {
        ConnectorOptions        opts     = ConnectorOptions.of(options);
        ConnectorProtocol       spoke    = protocolFor(model);
        String                  base     = opts.baseUrlOr(baseUrlFor(spoke), defaultBaseUrl);
        BackendSettings.Builder settings = settingsFor(model, credential, preference);

        switch (spoke) {
            case ANTHROPIC_MESSAGES:
                return new AnthropicBackend(settings.baseUrl(base).build());
            case GOOGLE_GENERATIVE_AI:
                return new GoogleGenerativeAIBackend(settings.baseUrl(base).build());
            case BEDROCK_CONVERSE:
                return new AmazonBedrockBackend(
                        settings.baseUrl(base)
                                .region(opts.bedrockRegion())
                                .awsCredentials(AwsSigV4Signer.Credentials.fromEnvironment())
                                .build());
            case OPENAI_CHAT:
            default:
                return new OpenAICompatibleBackend(
                        settings.baseUrl(opts.openAiChatBase(id, base))
                                .queryParams(opts.openAiChatQuery(id))
                                .build());
        }
    }

    /**
     * What every wire this connector builds is told, whichever protocol the model needs; each
     * wire reads the part that applies to it.
     *
     * @param model      the model id
     * @param credential the resolved credential
     * @param preference whether to ask this provider not to retain the request
     * @return the settings, still to be given the endpoint and anything only one wire takes
     */
    private BackendSettings.Builder settingsFor(String model, ProviderCredential credential,
                                                RetentionPreference preference) {
        Objects.requireNonNull(credential, "credential");
        return BackendSettings.builder(model)
                              .providerId(id)
                              .apiKey(credential.apiKey())
                              .apiKeySource(credential.source())
                              .authScheme(authScheme)
                              .headers(headersFor(preference))
                              .body(bodyFor(preference))
                              .wire(wireKnowledge)
                              .clock(Objects.requireNonNull(clock, () -> "The " + id + " connector"
                                      + " was given no clock; build its backends from onClock(clock)"));
    }

    /**
     * The headers a completion from this connector carries, merged in the order that decides
     * which word wins when two sources name the same header: the connector's own static headers,
     * then the client identification, then the retention preference, then the session. Package
     * visible because the merge order is a contract the gateway tests hold.
     *
     * <p>A new map per call rather than one held on the connector, because the preference can differ
     * between two backends built from the same connector -- a run may deliberately turn it off for
     * one model whose upstream will not agree to it.</p>
     *
     * @param preference whether to add the retention refusal
     * @return the headers to send, never null
     */
    Map<String, String> headersFor(RetentionPreference preference) {
        Map<String, String> merged = new LinkedHashMap<>(staticHeaders);
        // The one identification the wire asks of a client: its own name, rather than the HTTP
        // library's default. A connector that names a user agent of its own keeps theirs.
        merged.putIfAbsent("User-Agent", "CadetCoder/" + BuildInfo.current().version());
        if (preference == RetentionPreference.ASK_NOT_TO_RETAIN && !retention.headers().isEmpty()) {
            merged.putAll(retention.headers());
        }
        // Every name the connector asked for carries the same value: the run's conversation id,
        // which is what routing and prompt caching key on.
        merged.putAll(sessionHeaders());
        return merged;
    }

    /**
     * The request-body fields this connector needs, given the preference in force.
     *
     * <p>Where a provider reads its data-retention control from the body rather than a header:
     * OpenRouter restricts routing through {@code provider.zdr}, OpenAI suppresses stored history
     * through {@code store}. Nothing else is carried here, so an empty map is the ordinary case.</p>
     *
     * @param preference whether to ask for it
     * @return the fields to merge into the request body, never null
     */
    private Map<String, Object> bodyFor(RetentionPreference preference) {
        return preference == RetentionPreference.ASK_NOT_TO_RETAIN ? retention.body() : Map.of();
    }
}
