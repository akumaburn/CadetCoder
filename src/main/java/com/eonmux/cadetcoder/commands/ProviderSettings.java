package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.CompletionService;
import com.eonmux.cadetcoder.ai.ModelDirectory;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.config.ConfigStore;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * What the commands that connect a provider and choose a model work with: the configuration they
 * save the choice to, the session a listing is sent in, what is known of the providers and their
 * models, and the service that is told to choose its client again once the choice has changed.
 *
 * <p>Immutable as a holder; the parts are as thread-safe as they say.</p>
 *
 * @param config      the run's configuration, which a login or a choice of model is saved to
 * @param sessionId   the id of the run's session, which a listing from a gateway that routes by
 *                    conversation carries as a completion does
 * @param directory   the connectors, the catalogue, the providers' own listings and the windows
 * @param completions puts each request to the model, and chooses its client again when told to
 */
public record ProviderSettings(ConfigStore config, Supplier<String> sessionId,
                               ModelDirectory directory, CompletionService completions) {

    /**
     * Refuses a missing part, which the command would otherwise find only while it runs.
     *
     * @param config      the run's configuration
     * @param sessionId   the id of the run's session
     * @param directory   what is known of the providers and their models
     * @param completions puts each request to the model
     */
    public ProviderSettings {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(directory, "directory");
        Objects.requireNonNull(completions, "completions");
    }

    /** @return the model settings as the configuration holds them now */
    public AiConfig ai() {
        return config.getConfig().getAi();
    }

    /** @return the directory this tool keeps its files in, which holds a Copilot login */
    public Path baseDir() {
        return Paths.get(config.getConfig().getBaseDir());
    }

    /** @return the connectors, with the models each offers, as the current settings reach them */
    ConnectorSupport support() {
        return new ConnectorSupport(ai(), sessionId, directory);
    }
}
