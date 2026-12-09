package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.CompletionService;
import com.eonmux.cadetcoder.ai.providers.ProviderConnector;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.config.ConfigStore;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.OutputRouter;

/**
 * A provider's saved API key: asked for without being shown, saved to the configuration, and
 * removed from it again.
 *
 * <p>The key is never printed, logged or read from the command line. Changes the process-wide
 * configuration; not for concurrent use.</p>
 */
final class ApiKeyCredential {

    /** How asking for a key ended. */
    enum Outcome {
        /** A key was entered and saved. */
        SAVED,
        /** Nothing was entered, so nothing changed. */
        CANCELLED,
        /** The key could not be read safely or could not be saved. */
        FAILED
    }

    /** The run's configuration, which a saved or removed key is written to. */
    private final ConfigStore       config;
    /** Told to choose its client again once a key is saved or removed. */
    private final CompletionService completions;

    /**
     * @param config      the run's configuration, which a saved or removed key is written to
     * @param completions told to choose its client again once a key is saved or removed
     */
    ApiKeyCredential(ConfigStore config, CompletionService completions) {
        this.config      = config;
        this.completions = completions;
    }

    /**
     * Asks for the connector's API key and saves it.
     *
     * @param c the connector to authenticate
     * @return how it ended
     */
    Outcome askAndSave(ProviderConnector c) {
        OutputFormatter.printHeader("Authenticate " + c.getDisplayName());
        String environmentHint = ConnectorCredentials.environmentHint(c);
        if (!environmentHint.isEmpty()) {
            OutputFormatter.printInfo("Tip: you can also export "
                    + environmentHint + " instead of saving a key here.");
        }
        // Whether a secret can be read without echoing it back: on the shell's input line, which
        // draws one mark per character, or on a real java.io.Console.
        if (!OutputRouter.getInstance().canReadSecret()) {
            printNoEchoUnavailable(c);
            return Outcome.FAILED;
        }
        String key = OutputRouter.getInstance()
                .getSecretInput("Paste the API key for " + c.getId() + " (blank to cancel): ");
        if (key == null || key.trim().isEmpty()) {
            OutputFormatter.printInfo("Login cancelled - no key entered.");
            return Outcome.CANCELLED;
        }
        return save(c, key);
    }

    private Outcome save(ProviderConnector c, String key) {
        config.getConfig().getAi().saveProviderApiKey(c.getId(), key.trim());
        // The confirmation is gated on the write actually succeeding. Discarding saveConfig()'s
        // result would report success either way, so a key that never reached disk would be
        // announced as saved -- and the next run would silently have no credential.
        if (!config.saveConfig()) {
            OutputFormatter.printError("Could not save the API key for " + c.getId()
                    + "; the configuration file was not written.");
            return Outcome.FAILED;
        }
        completions.resetActiveClient();
        OutputFormatter.printSuccess("Saved API key for " + c.getId()
                + " (" + ConnectorCredentials.maskKey(key) + ").");
        return Outcome.SAVED;
    }

    /**
     * Explains why the key cannot be entered safely on the current (no-console) path and points
     * the user at secure alternatives. Never reads or prints a key value.
     */
    private static void printNoEchoUnavailable(ProviderConnector c) {
        OutputFormatter.printWarning("Cannot read the API key here without showing it on screen, "
                + "so it will not be requested on this prompt for security.");
        String environmentHint = ConnectorCredentials.environmentHint(c);
        if (!environmentHint.isEmpty()) {
            OutputFormatter.printInfo("Export " + environmentHint
                    + " before starting, then run 'login " + c.getId() + "' again.");
        }
        OutputFormatter.printInfo("Alternatively, run the 'login " + c.getId()
                + "' command in a terminal, where the key can be typed without being shown.");
    }

    /**
     * Removes the saved API key of a provider, and keeps it when the removal cannot be saved.
     *
     * @param id the provider id, already normalised
     * @return the exit code: 0 when removed or when none was saved, 1 when the file was not written
     */
    int remove(String id) {
        AiConfig ai      = config.getConfig().getAi();
        String                 removed = ai.forgetProviderApiKey(id);
        if (removed == null) {
            OutputFormatter.printInfo("No saved API key for " + id
                    + " (environment variables, if any, are left untouched).");
            return 0;
        }
        // The key is out of the map but not yet out of the file. If the write fails, put it back:
        // a process that believes it is logged out while config.json still holds the credential is
        // worse than the failure itself, because the user is told the key is gone and the next run
        // reads it straight back. This is the removal half of the save path above, which is gated
        // on the write for the same reason.
        if (!config.saveConfig()) {
            ai.saveProviderApiKey(id, removed);
            OutputFormatter.printError("Could not remove the API key for " + id
                    + "; the configuration file was not written and the key is still saved.");
            return 1;
        }
        completions.resetActiveClient();
        OutputFormatter.printSuccess("Removed saved API key for " + id + ".");
        return 0;
    }
}
