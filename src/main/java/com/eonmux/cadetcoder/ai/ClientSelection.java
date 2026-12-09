package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.util.Objects;

/**
 * Chooses the model this tool talks to, when nothing in this process has chosen one yet.
 *
 * <p>An explicitly configured connector is preferred. When one is configured and reachable it is
 * used directly and the local and API clients are never constructed: their constructors eagerly
 * probe the local llama-server endpoint (e.g. http://localhost:8012), and that probing shows the
 * user a spurious ConnectException before the configured remote provider is selected.</p>
 *
 * <p>Thread-safe: it keeps no state of its own; the caller keeps the choice.</p>
 */
public final class ClientSelection implements ModelChoice {

    /** The AI settings, which name the connector. */
    private final AiConfig ai;
    /** Builds a client for the connector the settings name. */
    private final ConnectorClients       connectors;
    /** Makes the legacy clients, which are only made when no connector answers. */
    private final AIClientFactory        legacy;

    /**
     * @param ai         the AI settings, which name the connector
     * @param connectors builds a client for the connector the settings name
     * @param legacy     makes the legacy clients, which are only made when no connector answers
     */
    public ClientSelection(AiConfig ai, ConnectorClients connectors,
                           AIClientFactory legacy) {
        this.ai         = Objects.requireNonNull(ai, "ai");
        this.connectors = Objects.requireNonNull(connectors, "connectors");
        this.legacy     = Objects.requireNonNull(legacy, "legacy");
    }

    @Override
    public AIClient choose() {
        AIClient connector = configuredConnector();
        if (connector != null) {
            return connector;
        }
        AIClient chosen = legacyClient(legacy.createLocalAIClient(), legacy.createAPIClient());
        if (chosen != null) {
            warnIfRetentionCannotBeAskedFor(ai);
        }
        return chosen;
    }

    @Override
    public AIClient forModel(String model) {
        return connectors.forModel(model);
    }

    /**
     * The configured opencode-style connector, when it is reachable.
     *
     * @return the connector client, or {@code null} when no provider is configured or it is not
     *         ready, so the caller goes on to the local and API clients
     */
    private AIClient configuredConnector() {
        if (ai.getProvider() == null || ai.getProvider().isBlank()) {
            return null;
        }
        try {
            ConnectorAIClient connectorClient = connectors.forConfiguredModel();
            if (connectorClient != null && connectorClient.isAvailable()) {
                // Which model is answering is a fact worth stating once, but it is not a SUCCESS:
                // the tick is reserved for something having completed, so that a run's ticks can be
                // read as "these things worked".
                OutputFormatter.printInfo("Using connector: " + connectorClient.getModelName());
                return connectorClient;
            }
            if (connectorClient != null) {
                OutputFormatter.printWarning("Configured provider '" + ai.getProvider()
                        + "' is not ready (missing credentials?); falling back to default selection.");
            }
        } catch (IllegalArgumentException | IllegalStateException unbuildable) {
            OutputFormatter.printWarning("Failed to initialize connector '" + ai.getProvider()
                    + "': " + unbuildable.getMessage());
        }
        return null;
    }

    /**
     * Picks whichever of the local and API clients answers.
     *
     * <p>A reachable local model wins. It is the one the user chose to run, it costs nothing per
     * request, and when it is not running the API is tried immediately after. There is no setting
     * that reverses this order.</p>
     *
     * @return the client, or {@code null} when neither answered
     */
    private static AIClient legacyClient(AIClient localClient, AIClient apiClient) {
        if (localClient == null && apiClient == null) {
            OutputFormatter.printError("Both AI clients are null");
            return null;
        }
        if (localClient != null && localClient.isAvailable()) {
            OutputFormatter.printInfo("Using local AI model: " + localClient.getModelName());
            return localClient;
        }
        if (apiClient != null && apiClient.isAvailable()) {
            OutputFormatter.printInfo("Using API client: " + apiClient.getModelName());
            return apiClient;
        }
        // Recorded, not announced: reaching here is not yet a failure the user has run into.
        // Selection also happens behind a plain question ("is a provider available?"), and
        // answering a question with an error line and a remedy is wrong twice over -- nothing has
        // been attempted, and when a request does follow, it reports the same thing again.
        DebugLogger.getInstance().debug("CompletionService",
                "No AI provider answered; the next request will report it.");
        return null;
    }

    /**
     * Says so when zero data retention is on and there is nothing that can be asked to honour it.
     *
     * <h2>Why this is worth a line</h2>
     *
     * <p>Zero data retention is a promise made by a provider, and asking for it is something only a
     * connector knows how to do -- a header on the ones that take a header, a body field on the ones
     * that take a field. The legacy client talks to whatever endpoint {@code ai.apiEndpoint} names
     * and has no such vocabulary, so on that path the setting is read by nothing. It defaults to on,
     * and {@code /config} reports it as on, which is precisely the situation in which a user believes
     * a promise is being made on their behalf and it is not.</p>
     */
    private static void warnIfRetentionCannotBeAskedFor(AiConfig ai) {
        if (!ai.isZeroDataRetention()) {
            return;
        }
        if (ai.getProvider() != null && !ai.getProvider().isBlank()) {
            return;
        }
        OutputFormatter.printWarning(
                "ai.zeroDataRetention is on, but no provider is configured, so nothing is being "
                + "asked of this endpoint. Run 'login' or 'models select' to connect one that "
                + "can be asked.");
    }
}
