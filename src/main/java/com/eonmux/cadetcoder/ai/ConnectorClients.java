package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.ai.providers.ProviderConnector;
import com.eonmux.cadetcoder.ai.providers.ProviderCredential;
import com.eonmux.cadetcoder.ai.providers.ProviderRegistry;
import com.eonmux.cadetcoder.ai.providers.RetentionPreference;
import com.eonmux.cadetcoder.auth.CredentialResolver;
import com.eonmux.cadetcoder.auth.GitHubCopilotAuth;
import com.eonmux.cadetcoder.auth.HttpCopilotTransport;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.logging.CadetLogger;
import com.eonmux.cadetcoder.net.LLMBackend;

import java.nio.file.Path;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;

/**
 * Builds a {@link ConnectorAIClient} for the provider the configuration names.
 *
 * <p>Resolves the credential from the per-provider config map, legacy fields, environment
 * variables, or (for Copilot) the OAuth flow, and builds the backend through the connector, in the
 * run's session, shaped as the run shapes every request.</p>
 *
 * <p>Thread-safe: its own state is fixed at construction, and each client it builds is new.</p>
 */
public final class ConnectorClients {

    private static final CadetLogger LOG = CadetLogger.getLogger(ConnectorClients.class);

    private final ClientSettings   settings;
    private final ProviderRegistry providers;
    private final RequestShaping   shaping;
    private final Clock            clock;

    /**
     * @param settings  the run's settings a client is built from
     * @param providers the connectors this tool knows how to call
     * @param shaping   what each request is shaped with before it goes out
     * @param clock     what a Copilot token's expiry is judged against, and the time the
     *                  connectors' backends read
     */
    public ConnectorClients(ClientSettings settings, ProviderRegistry providers,
                            RequestShaping shaping, Clock clock) {
        this.settings  = Objects.requireNonNull(settings, "settings");
        this.providers = Objects.requireNonNull(providers, "providers");
        this.shaping   = Objects.requireNonNull(shaping, "shaping");
        this.clock     = Objects.requireNonNull(clock, "clock");
    }

    /**
     * A client for the configured model.
     *
     * @return the client, or {@code null} when no provider is configured or its id is not one this
     *         tool knows
     */
    public ConnectorAIClient forConfiguredModel() {
        return forModel(settings.ai().getModel());
    }

    /**
     * A client for a model other than the configured one.
     *
     * <p>Everything except the model comes from the same configuration the active client was built
     * from: the provider, its credentials and its options. A run escalating to a stronger model is
     * still the same account talking to the same provider, and resolving a second set of
     * credentials for it would mean a hand-over could fail for a reason that has nothing to do with
     * the model that was named.</p>
     *
     * @param model the model to ask
     * @return the client, or {@code null} when no provider is configured or its id is not one this
     *         tool knows
     */
    public ConnectorAIClient forModel(String model) {
        AiConfig ai         = settings.ai();
        String                 providerId = ai.getProvider();
        if (providerId == null || providerId.isBlank()) {
            return null;
        }
        ProviderConnector connector = providers.get(providerId);
        if (connector == null) {
            LOG.warn("Configured AI provider '" + providerId + "' is not a known connector");
            return null;
        }
        Map<String, String> options = ai.getProviderOptions() != null
                ? ai.getProviderOptions().get(providerId) : null;
        LLMBackend backend = connector.inSession(settings.sessionId())
                                      .withWire(shaping.wire())
                                      .onClock(clock)
                                      .createBackend(model, credentialFor(connector), options,
                                                     retentionPreference(ai));
        return new ConnectorAIClient(connector, model, backend, shaping.images());
    }

    /** The connector's credential, as the configuration or the Copilot login holds it. */
    private ProviderCredential credentialFor(ProviderConnector connector) {
        String providerId = connector.getId();
        if ("github-copilot".equals(providerId)) {
            return copilotCredential(settings.baseDir().get(), clock);
        }
        AiConfig ai = settings.ai();
        return ProviderCredential.fixed(CredentialResolver.resolveApiKey(
                providerId, connector.getEnv(), ai.getProviderApiKeys(), legacyKeyFor(providerId, ai)));
    }

    /**
     * The Copilot token, re-minted as it nears expiry.
     *
     * <p>One auth object, held by the supplier, so the token it caches is reused until it is nearly
     * spent and re-minted after that. A Copilot token lives about twenty-five minutes and a client
     * is kept until the model or the login changes, so a token read once would still be sent long
     * after it had expired -- which is a 401 the retry policy rightly refuses to retry, on every
     * request for the rest of the session.</p>
     */
    private static ProviderCredential copilotCredential(Path baseDir, Clock clock) {
        GitHubCopilotAuth              auth   = new GitHubCopilotAuth(baseDir, clock,
                                                                      new HttpCopilotTransport());
        GitHubCopilotAuth.CopilotToken token  = auth.getValidCopilotToken();
        String                         apiKey = token != null ? token.token() : null;
        if (apiKey == null) {
            LOG.warn("GitHub Copilot is not authenticated; run the Copilot login flow first");
        }
        return new ProviderCredential(apiKey, () -> {
            GitHubCopilotAuth.CopilotToken fresh = auth.getValidCopilotToken();
            return fresh != null ? fresh.token() : null;
        });
    }

    /**
     * Whether the provider should be asked not to retain the request, as the user configured it.
     *
     * @param ai the AI settings
     * @return the preference; asking is the default a fresh configuration carries
     */
    private static RetentionPreference retentionPreference(AiConfig ai) {
        return ai.isZeroDataRetention()
               ? RetentionPreference.ASK_NOT_TO_RETAIN
               : RetentionPreference.PROVIDER_DEFAULT;
    }

    private static String legacyKeyFor(String providerId, AiConfig ai) {
        if ("openai".equals(providerId)) {
            return ai.getApiKey();
        }
        return null;
    }
}
