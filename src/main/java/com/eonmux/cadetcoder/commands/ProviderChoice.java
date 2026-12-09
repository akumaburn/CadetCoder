package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.catalog.ModelsDevModel;
import com.eonmux.cadetcoder.ai.providers.ProviderConnector;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.OutputRouter;
import com.eonmux.cadetcoder.ui.UnifiedOutput;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * The questions that choose a provider, where its server runs, and a model, asked on the TUI
 * prompt line (or the console outside the shell).
 *
 * <p>Holds only the settings it reads; each question blocks the calling thread until it is
 * answered.</p>
 */
final class ProviderChoice {

    /** The model settings, which say which connectors have a credential. */
    private final AiConfig ai;
    /** The models each connector offers, asked where its saved options say. */
    private final ConnectorSupport       support;
    /** The base directory, which holds a Copilot login. */
    private final Path                   baseDir;

    /**
     * @param support the connectors and their models, under the model settings: credentials, and
     *                where each connector's server is
     * @param baseDir the base directory, which holds a Copilot login
     */
    ProviderChoice(ConnectorSupport support, Path baseDir) {
        this.ai      = support.ai();
        this.support = support;
        this.baseDir = baseDir;
    }

    /**
     * Lists connectors and asks the user to choose one.
     *
     * @param title the heading above the list
     * @return the connector chosen, or {@code null} if cancelled or invalid
     */
    ProviderConnector promptForProvider(String title) {
        List<ProviderConnector> all = support.connectors();
        OutputFormatter.printHeader(title);
        for (int i = 0; i < all.size(); i++) {
            ProviderConnector c = all.get(i);
            UnifiedOutput.printf("  %2d. %-22s %-26s [%s]%n",
                    i + 1, c.getId(), c.getDisplayName(), ConnectorCredentials.credentialStatus(c, ai, baseDir));
        }
        String choice = OutputRouter.getInstance()
                .getUserInput("Select a provider (number or id, blank to cancel): ");
        return resolveProviderChoice(all, choice);
    }

    /**
     * Resolves a typed provider choice (1-based number or id) against the given list.
     *
     * @param all    the connectors offered
     * @param choice what was typed, possibly {@code null}
     * @return the connector, or {@code null} when the choice names none
     */
    static ProviderConnector resolveProviderChoice(List<ProviderConnector> all, String choice) {
        if (choice == null) {
            return null;
        }
        String t = choice.trim();
        if (t.isEmpty()) {
            return null;
        }
        try {
            int idx = Integer.parseInt(t);
            if (idx >= 1 && idx <= all.size()) {
                return all.get(idx - 1);
            }
            OutputFormatter.printError("Number out of range: " + idx);
            return null;
        } catch (NumberFormatException notANumber) {
            ProviderConnector byId = byId(all, t);
            if (byId == null) {
                OutputFormatter.printError("Unknown provider: " + t);
            }
            return byId;
        }
    }

    /** The connector offered under this id, compared without regard to case. */
    private static ProviderConnector byId(List<ProviderConnector> all, String id) {
        String wanted = id.toLowerCase(Locale.ROOT);
        return all.stream().filter(c -> c.getId().equals(wanted)).findFirst().orElse(null);
    }

    /**
     * Asks where the connector's server runs, when it may run on any machine.
     *
     * <p>A local OpenAI-compatible server is as often on another machine on the network as on this
     * one; see {@link ServerAddress}. The question shows the address in use, and Enter keeps it.</p>
     *
     * @param c the connector about to be used
     * @return the answer; {@link ServerAddress.Answer#KEEP} for a connector that is not asked
     */
    ServerAddress.Answer promptForAddress(ProviderConnector c) {
        if (!ServerAddress.asksWhere(c)) {
            return ServerAddress.Answer.KEEP;
        }
        String inUse = ServerAddress.inUse(c, support.options(c.getId()));
        String typed = OutputRouter.getInstance().getUserInput(
                "Where does the " + c.getId() + " server run? host:port or URL (Enter keeps "
                + inUse + "): ");
        try {
            String address = ServerAddress.read(typed, inUse);
            return address.equals(inUse) ? ServerAddress.Answer.KEEP
                                         : ServerAddress.Answer.at(address);
        } catch (IllegalArgumentException unreadable) {
            OutputFormatter.printError(unreadable.getMessage());
            return ServerAddress.Answer.CANCELLED;
        }
    }

    /**
     * Lists the connector's models and asks which to use.
     *
     * @param c     the connector
     * @param where where its server runs, from {@link #promptForAddress}
     * @return the model id chosen, or {@code null} when none was
     */
    String promptForModel(ProviderConnector c, ServerAddress.Answer where) {
        List<ModelsDevModel> models = support.models(c, support.optionsAt(c.getId(), where));
        if (models.isEmpty()) {
            return askForModelId(c, where);
        }
        // Every model is listed: the list is what the user chooses from, and one cut at forty left
        // the rest choosable only by someone who already knew their ids.
        OutputFormatter.printHeader(c.getDisplayName() + " models (" + models.size() + ")");
        for (int i = 0; i < models.size(); i++) {
            ModelsDevModel m = models.get(i);
            UnifiedOutput.printf("  %3d. %-40s %s%n",
                    i + 1, m.getId(), m.getName() != null ? m.getName() : "");
        }
        String choice = OutputRouter.getInstance().getUserInput(
                "Select a model (number, or type any model id; blank to cancel): ");
        return modelChosen(models, choice);
    }

    /** Asks for a model id outright, for a connector that named no models. */
    private String askForModelId(ProviderConnector c, ServerAddress.Answer where) {
        if (ServerAddress.asksWhere(c)) {
            OutputFormatter.printInfo("No model list came back from "
                    + ServerAddress.inUse(c, support.optionsAt(c.getId(), where))
                    + "; type the model id if the server is not running yet.");
        }
        String m = OutputRouter.getInstance()
                .getUserInput("Enter the model id for " + c.getId() + " (blank to cancel): ");
        return (m == null || m.trim().isEmpty()) ? null : m.trim();
    }

    /**
     * Reads a model choice typed against a numbered list.
     *
     * @param models the models listed
     * @param choice what was typed, possibly {@code null}
     * @return the model id, or {@code null} when the choice was blank or out of range
     */
    static String modelChosen(List<ModelsDevModel> models, String choice) {
        if (choice == null || choice.trim().isEmpty()) {
            return null;
        }
        String t = choice.trim();
        try {
            int idx = Integer.parseInt(t);
            if (idx >= 1 && idx <= models.size()) {
                return models.get(idx - 1).getId();
            }
            OutputFormatter.printError("Number out of range: " + idx);
            return null;
        } catch (NumberFormatException notANumber) {
            return t; // a model id, used as given: a server may serve models it does not list
        }
    }
}
