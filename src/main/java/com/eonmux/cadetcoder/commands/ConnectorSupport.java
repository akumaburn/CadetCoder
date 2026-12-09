package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.ModelDirectory;
import com.eonmux.cadetcoder.ai.catalog.ModelsDevModel;
import com.eonmux.cadetcoder.ai.catalog.ModelsDevProvider;
import com.eonmux.cadetcoder.ai.catalog.ProviderModelListing;
import com.eonmux.cadetcoder.ai.providers.ProviderConnector;
import com.eonmux.cadetcoder.auth.CredentialResolver;
import com.eonmux.cadetcoder.config.AiConfig;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * The connectors the connector and model commands ({@link LoginCommand}, {@link ModelsCommand})
 * work with, and the models each one offers.
 *
 * <p>Credentials are described by {@link ConnectorCredentials}, the interactive questions are
 * asked by {@link ProviderChoice}, and the choice is saved by {@link ActiveModel}. Holds only the
 * model settings it reads and where the session's id comes from; safe for use from any thread.</p>
 */
final class ConnectorSupport {

    /** Connector id for GitHub Copilot (authenticated via the OAuth device flow, not a saved key). */
    static final String COPILOT_ID = "github-copilot";

    /** The provider option that holds where a connector's server is. */
    static final String BASE_URL_OPTION = "baseURL";

    /** The model settings: the saved keys and per-provider options a listing goes by. */
    private final AiConfig ai;
    /** The id of the run's session, which a gateway that routes by conversation is sent. */
    private final Supplier<String>       sessionId;
    /** The connectors, the catalogue and what each provider lists of its own models. */
    private final ModelDirectory         directory;

    /**
     * @param ai        the model settings: the saved keys and per-provider options a listing goes by
     * @param sessionId the id of the run's session, which a listing from a gateway that routes by
     *                  conversation carries as a completion does
     * @param directory the connectors, the catalogue and what each provider lists of its own
     *                  models
     */
    ConnectorSupport(AiConfig ai, Supplier<String> sessionId,
                     ModelDirectory directory) {
        this.ai        = ai;
        this.sessionId = Objects.requireNonNull(sessionId, "sessionId");
        this.directory = Objects.requireNonNull(directory, "directory");
    }

    /** @return the model settings: the saved keys and per-provider options a listing goes by */
    AiConfig ai() {
        return ai;
    }

    /**
     * Every registered connector.
     *
     * @return a copy of the registry's connectors, in registry order
     */
    List<ProviderConnector> connectors() {
        return new ArrayList<>(directory.providers().all());
    }

    /**
     * The connector with this id, compared without regard to case or surrounding space.
     *
     * @param id the id as typed, possibly {@code null}
     * @return the connector, or {@code null} when none has that id
     */
    ProviderConnector connector(String id) {
        if (id == null) {
            return null;
        }
        return directory.providers().get(id.trim().toLowerCase(Locale.ROOT));
    }

    /**
     * Every model this connector offers.
     *
     * <p>The catalogue is preferred where it has an answer, because it carries pricing, context
     * limits and capability flags that a listing from the provider does not. Where it has none --
     * a gateway newer than the catalogue, a local server, an endpoint inside a company -- the
     * provider is asked directly, rather than the user being asked to remember model ids. A
     * connector whose plan decides its models asks the provider first; see
     * {@link ProviderConnector#listsModelsLive()}.</p>
     *
     * <p>{@link ProviderModelListing} remembers each answer, so the views of one {@code models}
     * command that want the same list send one request for it.</p>
     *
     * @param c the connector
     * @return its models, in catalogue or provider order; empty when neither source would say
     */
    List<ModelsDevModel> models(ProviderConnector c) {
        return models(c, options(c.getId()));
    }

    /**
     * The models this connector offers, as a view of every connector shows them.
     *
     * <p>The same as {@link #models(ProviderConnector)}, except that a connector whose plan decides
     * its models answers from the catalogue. Such connectors can share one key variable across
     * platforms, and the four GLM connectors do: a view of every connector would send a key for one
     * platform to the other platform's host, when the user asked about neither. The list of the one
     * connector still asks the provider.</p>
     *
     * @param c the connector
     * @return its models; empty when neither source would say
     */
    List<ModelsDevModel> modelsWithoutThePlan(ProviderConnector c) {
        Map<String, String> options = options(c.getId());
        ModelsDevProvider cat = directory.catalog().getProvider(c.getId());
        if (cat != null && !cat.getModels().isEmpty()) {
            return new ArrayList<>(cat.getModels().values());
        }
        if (c.listsModelsLive()) {
            return List.of();
        }
        return new ArrayList<>(
                directory.listings().fetchForEveryConnector(c.inSession(sessionId), resolvedKey(c), options));
    }

    /**
     * Every model this connector offers, asked of the server at the given options' address.
     *
     * @param c       the connector
     * @param options the options a listing goes by, which may name an address not yet saved
     * @return its models, empty when neither the catalogue nor the provider would say
     */
    List<ModelsDevModel> models(ProviderConnector c, Map<String, String> options) {
        if (c.listsModelsLive()) {
            List<ModelsDevModel> live = liveModels(c, options);
            if (!live.isEmpty()) {
                return live;
            }
        }
        ModelsDevProvider cat = directory.catalog().getProvider(c.getId());
        if (cat != null && !cat.getModels().isEmpty()) {
            return new ArrayList<>(cat.getModels().values());
        }
        return new ArrayList<>(directory.listings().fetch(c.inSession(sessionId), resolvedKey(c), options));
    }

    /**
     * The models a live-listing connector's provider names, each described from the catalogue.
     *
     * <p>Asked only with a key. These providers authenticate their list, so without one the answer
     * is a refusal, and the catalogue is the better answer. The catalogue is also the answer when
     * the provider cannot be reached. A model the catalogue does not describe is still offered, by
     * its id, because the provider has just said the key may call it.</p>
     *
     * @param c       a connector for which {@link ProviderConnector#listsModelsLive()} holds
     * @param options the options a listing goes by
     * @return the models in the provider's order, or empty when it could not be asked
     */
    private List<ModelsDevModel> liveModels(ProviderConnector c, Map<String, String> options) {
        String key = resolvedKey(c);
        if (key == null || key.isBlank()) {
            return List.of();
        }
        List<ModelsDevModel> described = new ArrayList<>();
        for (ModelsDevModel listed : directory.listings().fetch(c.inSession(sessionId), key, options)) {
            ModelsDevModel known = directory.catalog().findServedModel(c.getId(), listed.getId());
            described.add(known == null ? listed : under(listed.getId(), known));
        }
        return described;
    }

    /**
     * A catalogue entry, under the id the provider listed it by.
     *
     * <p>The id is what {@code models use} sends back to the provider, so it stays the provider's
     * spelling even when the entry was found under another, such as a different letter case.</p>
     */
    private static ModelsDevModel under(String id, ModelsDevModel known) {
        return id.equals(known.getId()) ? known : known.withId(id);
    }

    /**
     * Whether this connector publishes its own model list rather than appearing in the catalogue.
     *
     * @param c the connector
     * @return whether {@code models <id>} would ask the provider itself
     */
    boolean listsItsOwnModels(ProviderConnector c) {
        ModelsDevProvider cat = directory.catalog().getProvider(c.getId());
        return (cat == null || cat.getModels().isEmpty()) && ProviderModelListing.supports(c);
    }

    /** The credential a listing request carries, resolved by the rules a completion uses. */
    private String resolvedKey(ProviderConnector c) {
        return CredentialResolver.resolveApiKey(c.getId(), c.getEnv(), ai.getProviderApiKeys(), null);
    }

    /**
     * The configured per-provider options, so a listing goes where a completion would go.
     *
     * @param providerId the connector
     * @return its options, empty when none are configured
     */
    Map<String, String> options(String providerId) {
        return optionsOf(ai, providerId);
    }

    /**
     * The per-provider options one set of model settings configures.
     *
     * @param ai         the model settings
     * @param providerId the connector
     * @return its options, empty when none are configured
     */
    static Map<String, String> optionsOf(AiConfig ai, String providerId) {
        Map<String, String> options = ai.getProviderOptions().get(providerId);
        return options == null ? Map.of() : options;
    }

    /**
     * The configured options, with the address from an answer in place of the saved one.
     *
     * @param providerId the connector
     * @param where      where its server runs, from {@link ProviderChoice#promptForAddress}
     * @return the options a listing at that address goes by
     */
    Map<String, String> optionsAt(String providerId, ServerAddress.Answer where) {
        Map<String, String> saved = options(providerId);
        if (where.baseUrl() == null) {
            return saved;
        }
        Map<String, String> moved = saved == null ? new LinkedHashMap<>() : new LinkedHashMap<>(saved);
        moved.put(BASE_URL_OPTION, where.baseUrl());
        return moved;
    }
}
