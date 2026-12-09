package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.providers.ProviderConnector;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.OutputRouter;

import java.util.Objects;

/**
 * The offer that follows a login: to make the connector just logged in to the active provider, and
 * to pick its model.
 *
 * <p>Holds only the run's configuration; each question blocks the calling thread until it is
 * answered.</p>
 */
final class ProviderActivation {

    /**
     * The configuration the active provider and model are written to, the connectors and their
     * models, and the service told to choose its client again.
     */
    private final ProviderSettings settings;

    /**
     * @param settings the configuration the active provider and model are written to, the
     *                 connectors and their models, and the service told to choose its client again
     */
    ProviderActivation(ProviderSettings settings) {
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    /**
     * Offers to make the connector the active provider and pick a model. Declining leaves
     * the saved credential in place without changing the active provider.
     *
     * @param c the connector a credential was just saved for
     * @return the exit code: 1 when the person cancelled at the address, 0 otherwise
     */
    int offer(ProviderConnector c) {
        AiConfig ai = settings.ai();
        if (isInUseWithAModel(c, ai) || !activationAccepted(c)) {
            return 0;
        }
        ProviderChoice       choice = new ProviderChoice(settings.support(), settings.baseDir());
        ServerAddress.Answer where  = choice.promptForAddress(c);
        if (where.cancelled()) {
            OutputFormatter.printInfo("Provider not changed.");
            return 1;
        }
        String model = choice.promptForModel(c, where);
        new ActiveModel(settings).apply(c.getId(), model, where);
        return 0;
    }

    /** Whether the connector is already the provider in use, with a model; says so when it is. */
    private static boolean isInUseWithAModel(ProviderConnector c, AiConfig ai) {
        if (!c.getId().equals(ai.getProvider()) || ai.getModel() == null || ai.getModel().isBlank()) {
            return false;
        }
        OutputFormatter.printInfo(c.getId() + " is the active provider, with model "
                + ai.getModel() + ". Run '" + CommandUsage.prefix()
                + "models select' to pick another model.");
        return true;
    }

    /** Asks whether to switch to the connector; says how to switch later when the answer is no. */
    private static boolean activationAccepted(ProviderConnector c) {
        boolean activate = OutputRouter.getInstance()
                .getConfirmation("Use " + c.getId() + " as the active provider and pick a model now?");
        if (!activate) {
            OutputFormatter.printInfo("Credential saved. Run '" + CommandUsage.prefix() + "models use "
                    + c.getId() + " <model>' or '" + CommandUsage.prefix()
                    + "models select' when you want to switch.");
        }
        return activate;
    }
}
