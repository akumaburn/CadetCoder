package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.CompletionService;
import com.eonmux.cadetcoder.ai.providers.ProviderConnector;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.config.ConfigStore;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Makes a provider and model the ones that answer, and saves the choice.
 *
 * <p>Changes the run's configuration; callers on several threads must not choose at once.</p>
 */
final class ActiveModel {

    /** The run's configuration, which the choice is written to. */
    private final ConfigStore       config;
    /** The connector a choice names, looked up for the confirmation. */
    private final ConnectorSupport  support;
    /** Told to choose its client again once the choice is saved. */
    private final CompletionService completions;

    /**
     * @param settings the configuration the choice is written to, the connectors it names, and the
     *                 service told to choose its client again
     */
    ActiveModel(ProviderSettings settings) {
        this.config      = settings.config();
        this.support     = settings.support();
        this.completions = settings.completions();
    }

    /**
     * Persists the active provider and model, and the address of its server when one was given.
     *
     * @param providerId the connector
     * @param model      the model, or {@code null} to keep the configured one
     * @param where      where the server runs, from {@link ProviderChoice#promptForAddress}
     * @return whether the configuration was saved
     */
    boolean apply(String providerId, String model, ServerAddress.Answer where) {
        return apply(providerId, model, where, null);
    }

    /**
     * Persists the active provider and model, where its server runs, and its input window, then
     * resets the cached AI client so the change takes effect on the next request.
     *
     * <p>The success confirmation is gated on the save result: if persistence fails, an error
     * is reported and no "active model set" message is printed, so the user is never told the
     * change stuck when it did not. The confirmation deliberately omits the on-disk config path
     * to avoid disclosing it on every write.</p>
     *
     * @param providerId the connector
     * @param model      the model, or {@code null} to keep the configured one
     * @param where      where the server runs, from {@link ProviderChoice#promptForAddress}
     * @param window     the model's input window in tokens, or {@code null} to leave it as it is
     * @return whether the configuration was saved
     */
    boolean apply(String providerId, String model, ServerAddress.Answer where, Integer window) {
        List<String> chosen = recordChoice(providerId, model, where, window);
        boolean saved = config.saveChoice(chosen.toArray(new String[0]));
        if (!saved) {
            OutputFormatter.printError("Could not save the configuration; "
                    + "the active model was not persisted.");
            return false;
        }
        completions.resetActiveClient();
        confirm(providerId, model, window);
        return true;
    }

    /**
     * Writes the choice into the live configuration.
     *
     * @return the names of the settings that changed, for saving
     */
    private List<String> recordChoice(String providerId, String model,
                                      ServerAddress.Answer where, Integer window) {
        AiConfig ai = config.getConfig().getAi();
        ai.setProvider(providerId);
        List<String> chosen = new ArrayList<>(List.of("ai.provider"));
        if (isNamed(model)) {
            ai.setModel(model);
            chosen.add("ai.model");
        }
        if (where.baseUrl() != null) {
            ai.setProviderOption(providerId, ConnectorSupport.BASE_URL_OPTION, where.baseUrl());
            chosen.add("ai.providerOptions." + providerId + "." + ConnectorSupport.BASE_URL_OPTION);
        }
        if (window != null) {
            ai.giveModelWindow(AiConfig.modelWindowKey(providerId, ai.getModel()), window);
            chosen.add("ai.modelContextTokens");
        }
        return chosen;
    }

    private void confirm(String providerId, String model, Integer window) {
        ProviderConnector   c       = support.connector(providerId);
        Map<String, String> options = ConnectorSupport.optionsOf(config.getConfig().getAi(), providerId);
        OutputFormatter.printSuccess("Active model set to " + providerId
                + (isNamed(model) ? "/" + model : "")
                + (ServerAddress.asksWhere(c) ? " at " + ServerAddress.inUse(c, options) : "")
                + (window != null ? String.format(", taking %,d input tokens", window) : ""));
    }

    private static boolean isNamed(String model) {
        return model != null && !model.isBlank();
    }
}
