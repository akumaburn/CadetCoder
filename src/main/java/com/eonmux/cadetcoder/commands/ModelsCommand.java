package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.ContextWindow;
import com.eonmux.cadetcoder.ai.catalog.ModelCatalog;
import com.eonmux.cadetcoder.ai.providers.ProviderConnector;
import com.eonmux.cadetcoder.ai.providers.ProviderRegistry;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.UnifiedOutput;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Lists the connectors and the models.dev catalog &mdash; the opencode-style provider and
 * model database &mdash; and configures the active model.
 *
 * <pre>
 *   models                          summary of the catalog + connectors
 *   models providers                list the built-in connectors
 *   models &lt;providerId&gt;              list the models offered by a catalog provider
 *   models find &lt;text&gt;               search models across all providers by id/name
 *   models current                  show the active provider + model
 *   models use &lt;provider&gt; [model] [--context=&lt;tokens&gt;]
 *                                   set the active provider (and model, and its window)
 *   models select                   interactively choose a provider and model
 *   models context [&lt;tokens&gt;|clear]  show, set or clear the active model's input window
 * </pre>
 *
 * <h2>Why a window can be given by hand</h2>
 *
 * <p>Every prompt is measured against the model's input window. The catalog publishes it for the
 * models it knows; a model on a local server or a private deployment is not among them and is
 * otherwise assumed to take {@value ContextWindow#DEFAULT_TOKENS} tokens. The window is recorded
 * for the provider and model it belongs to, so it stops applying when another model is chosen.</p>
 */
@picocli.CommandLine.Command (name = "models", description = "List AI providers/models and configure the active model")
public final class ModelsCommand implements CommandRegistry.Command {

    /** The option of {@code models use} that gives the model's input window. */
    private static final String CONTEXT_OPTION = "--context=";

    /** The subcommands, each with the words that name it. */
    private enum Verb {
        PROVIDERS("providers", "connectors", "--connectors"),
        FIND("find", "search"),
        CURRENT("current", "active"),
        USE("use", "set"),
        SELECT("select", "pick"),
        CONTEXT("context", "window"),
        /** Any other word, which names a provider whose models are listed. */
        PROVIDER_MODELS;

        private final List<String> words;

        Verb(String... words) {
            this.words = List.of(words);
        }

        static Verb named(String word) {
            return Arrays.stream(values()).filter(verb -> verb.words.contains(word)).findFirst()
                         .orElse(PROVIDER_MODELS);
        }

        /**
         * Whether the subcommand switches or saves the active model, which only the user may do.
         * The window is a change only when a value is given; alone it is shown.
         */
        boolean changesTheSetup(String[] args) {
            return this == USE || this == SELECT || (this == CONTEXT && args.length > 1);
        }
    }

    /**
     * The configuration the active model and windows given by hand are written to, the connectors
     * and their models, and the service told to choose its client again.
     */
    private final ProviderSettings settings;

    /**
     * @param settings the configuration the active model and windows are written to, the
     *                 connectors and their models, and the service told to choose its client again
     */
    public ModelsCommand(ProviderSettings settings) {
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    /** @return the base directory, which holds a Copilot login */
    private Path baseDir() {
        return settings.baseDir();
    }

    @Override
    public int execute(String[] args) {
        Verb verb = Verb.named(args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "");
        if (verb.changesTheSetup(args)) {
            Integer refused = ModelDispatch.refuseSetupChange("models " + args[0]);
            if (refused != null) {
                return refused;
            }
        }
        return run(verb, args);
    }

    /**
     * Runs the subcommand named.
     *
     * @param verb the subcommand
     * @param args the arguments, the first naming the subcommand
     * @return the exit code
     */
    private int run(Verb verb, String[] args) {
        ModelCatalog     catalog  = settings.directory().catalog();
        ProviderRegistry registry = settings.directory().providers();
        if (args.length == 0) {
            return new ModelCatalogView(support()).printSummary(catalog, registry);
        }
        switch (verb) {
            case PROVIDERS:
                return new ConnectorTable(support()).printConnectors(registry);
            case FIND:
                return find(catalog, registry, args);
            case CURRENT:
                return printCurrent();
            case USE:
                return useModel(args);
            case SELECT:
                return selectInteractive();
            case CONTEXT:
                return windowSetting().context(args);
            default:
                return new ModelCatalogView(support()).printProviderModels(
                        catalog, args[0].toLowerCase(Locale.ROOT));
        }
    }

    /**
     * {@code models find <text>}. "find" is the CLI verb; "search" is accepted as an alias for the
     * interactive shell (in the picocli CLI path the bare word "search" is intercepted by the
     * top-level search command, so "models find <text>" is the portable form).
     */
    private int find(ModelCatalog catalog, ProviderRegistry registry, String[] args) {
        if (args.length < 2) {
            OutputFormatter.printError("Which text should I search the model names for?");
            OutputFormatter.printInfo("Usage: " + CommandUsage.prefix() + "models find <text>");
            return 1;
        }
        return new ModelCatalogView(support()).search(catalog, registry, args[1]);
    }

    /** @return the model settings, as the configuration holds them now */
    private AiConfig ai() {
        return settings.ai();
    }

    /** @return the connectors and their models, under the model settings as they are now */
    private ConnectorSupport support() {
        return settings.support();
    }

    /** @return the window of the model in force, which {@code models context} shows and sets */
    private ModelWindowSetting windowSetting() {
        return new ModelWindowSetting(settings.config(), settings.directory().windows());
    }

    /** Shows the currently configured connector provider and model. */
    private int printCurrent() {
        AiConfig ai = ai();
        OutputFormatter.printHeader("Active model");
        String provider = ai.getProvider();
        if (provider == null || provider.isBlank()) {
            OutputFormatter.printInfo("No connector provider is configured "
                    + "(falling back to the legacy local/API client).");
            OutputFormatter.printInfo("Model: " + ai.getModel());
            OutputFormatter.printInfo("Run '" + CommandUsage.prefix() + "models select' or '"
                    + CommandUsage.prefix() + "login' to choose a provider.");
            return 0;
        }
        ProviderConnector c = support().connector(provider);
        UnifiedOutput.printf("  Provider: %s%s%n", provider,
                c != null ? " (" + c.getDisplayName() + ")" : " (unknown connector)");
        UnifiedOutput.printf("  Model:    %s%n", ai.getModel());
        windowSetting().printWindow();
        if (c != null) {
            UnifiedOutput.printf("  Auth:     %s%n", ConnectorCredentials.credentialStatus(c, ai, baseDir()));
        }
        return 0;
    }

    /**
     * {@code models use <provider> [model] [--context=<tokens>]} - sets the active provider,
     * prompting for a model if omitted.
     */
    private int useModel(String[] args) {
        List<String> words  = new ArrayList<>();
        Integer      window = null;
        for (String arg : args) {
            if (!arg.toLowerCase(Locale.ROOT).startsWith(CONTEXT_OPTION)) {
                words.add(arg);
                continue;
            }
            int tokens = ModelWindowSetting.windowOf(arg.substring(CONTEXT_OPTION.length()));
            if (tokens <= 0) {
                ModelWindowSetting.refuseWindow(arg.substring(CONTEXT_OPTION.length()));
                return 1;
            }
            window = tokens;
        }
        return useModel(words, window);
    }

    /**
     * Makes the provider and model named the active ones.
     *
     * @param words  the words of the command, options removed
     * @param window the window given, or {@code null}
     * @return the exit code
     */
    private int useModel(List<String> words, Integer window) {
        if (words.size() < 2) {
            OutputFormatter.printError("Which provider should I use?");
            OutputFormatter.printInfo("Usage: " + CommandUsage.prefix()
                    + "models use <provider> [model] [" + CONTEXT_OPTION + "<tokens>]");
            return 1;
        }
        ProviderConnector c = support().connector(words.get(1));
        if (c == null) {
            OutputFormatter.printError("Unknown provider: " + words.get(1));
            OutputFormatter.printInfo("Run '" + CommandUsage.prefix() + "models providers' to see connectors.");
            return 1;
        }
        if (words.size() >= 3) {
            warnIfNoCredential(c);
            return new ActiveModel(settings).apply(c.getId(), words.get(2), ServerAddress.Answer.KEEP,
                                                 window) ? 0 : 1;
        }
        if (window != null) {
            OutputFormatter.printError("A window belongs to one model; name the model too.");
            OutputFormatter.printInfo("Usage: " + CommandUsage.prefix()
                    + "models use <provider> <model> " + CONTEXT_OPTION + "<tokens>");
            return 1;
        }
        return chooseModelOf(c);
    }

    /**
     * Asks where the connector's server runs when that is the user's to say, then which model to
     * use, and makes the choice active.
     *
     * @param c the connector chosen
     * @return the exit code
     */
    private int chooseModelOf(ProviderConnector c) {
        ProviderChoice       choice = new ProviderChoice(support(), baseDir());
        ServerAddress.Answer where  = choice.promptForAddress(c);
        if (where.cancelled()) {
            OutputFormatter.printInfo("Provider not changed.");
            return 1;
        }
        String model = choice.promptForModel(c, where);
        if (model == null) {
            OutputFormatter.printInfo("No model selected; provider not changed.");
            return 0;
        }
        Integer window = windowSetting().askWindowOf(c.getId(), model);
        warnIfNoCredential(c);
        return new ActiveModel(settings).apply(c.getId(), model, where, window) ? 0 : 1;
    }

    /** Fully interactive provider + model picker. */
    private int selectInteractive() {
        ProviderConnector c = new ProviderChoice(support(), baseDir()).promptForProvider("Select a provider");
        if (c == null) {
            OutputFormatter.printInfo("Selection cancelled.");
            return 0;
        }
        return chooseModelOf(c);
    }

    private void warnIfNoCredential(ProviderConnector c) {
        if (!ConnectorCredentials.hasCredential(c, ai(), baseDir())) {
            OutputFormatter.printWarning("No credential found for " + c.getId()
                    + ". Run '" + CommandUsage.prefix() + "login " + c.getId()
                    + "' to authenticate before chatting.");
        }
    }

    @Override
    public String getUsage() {
        return "models                                  the catalog and the connectors\n"
             + "models providers                        every connector, with its protocol\n"
             + "models <provider>                       the models one provider offers\n"
             + "models find <text>                      search every model by id or name\n"
             + "models current                          the active provider, model and window\n"
             + "models use <provider> [model] [--context=<tokens>]\n"
             + "                                        make a model the one that answers\n"
             + "models select                           choose a provider and model by prompts\n"
             + "models context [<tokens>|clear]         show, give or remove the active window";
    }
}
