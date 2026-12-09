package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.catalog.ModelCatalog;
import com.eonmux.cadetcoder.ai.catalog.ModelsDevModel;
import com.eonmux.cadetcoder.ai.catalog.ModelsDevProvider;
import com.eonmux.cadetcoder.ai.providers.ProviderConnector;
import com.eonmux.cadetcoder.ai.providers.ProviderRegistry;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.UnifiedOutput;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The read-only views of {@code models}: the catalog summary, one provider's models and a search
 * across every model. The tables with a row per connector are {@link ConnectorTable}'s.
 *
 * <p>Holds only the settings it reads; changes nothing it shows.</p>
 */
final class ModelCatalogView {

    /** The model settings: which model is active, and how each connector is reached. */
    private final AiConfig ai;
    /** The models each connector offers. */
    private final ConnectorSupport       support;

    /** @param support the connectors and their models, under the model settings */
    ModelCatalogView(ConnectorSupport support) {
        this.ai      = support.ai();
        this.support = support;
    }

    /**
     * The catalog in numbers, the connectors with how many models each offers, and how to choose.
     *
     * @param catalog  the models.dev catalog
     * @param registry the connectors
     * @return the exit code
     */
    int printSummary(ModelCatalog catalog, ProviderRegistry registry) {
        Map<String, ModelsDevProvider> providers = catalog.getProviders();
        int totalModels = providers.values().stream().mapToInt(p -> p.getModels().size()).sum();

        OutputFormatter.printHeader("Model catalog (models.dev)");
        OutputFormatter.printInfo(providers.size() + " providers, " + totalModels + " models available.");
        if (ai.getProvider() != null && !ai.getProvider().isBlank()) {
            OutputFormatter.printInfo("Active: " + ai.getProvider() + "/" + ai.getModel());
        }
        new ConnectorTable(support).printModelCounts(registry);
        printHowToChoose();
        return 0;
    }

    /**
     * The two commands that change which model answers.
     *
     * <h2>Why this is a section rather than a sentence</h2>
     *
     * <p>Six commands were listed across two run-on lines, in the order they appear in the source
     * rather than the order anyone uses them, and none of them said which one actually selects a
     * model. Choosing one is two steps: see what a connector offers, then name one. Those two are
     * numbered here and the rest is listed after them.</p>
     */
    private static void printHowToChoose() {
        String p = CommandUsage.prefix();
        OutputFormatter.printHeader("Choosing a model");
        UnifiedOutput.printf("  1. %smodels <connector>%n", p);
        UnifiedOutput.printf("     lists the models that connector offers%n");
        UnifiedOutput.printf("  2. %smodels use <connector> <model>%n", p);
        UnifiedOutput.printf("     makes one of them the model that answers%n");
        OutputFormatter.printInfo("Or '" + p + "models select' to do both, one prompt at a time.");
        OutputFormatter.printInfo("Also: '" + p + "models find <text>' searches every model, '" + p
                + "models current' shows the active one, '" + p
                + "models context <tokens>' gives its input window, '" + p
                + "login <connector>' saves a credential.");
    }

    /**
     * What to call a provider, from whichever of the two sources can say.
     *
     * @param provider   the catalog entry, or {@code null} if the catalog does not carry it
     * @param connector  the local connector, or {@code null} if none implements it
     * @param providerId the id, which is always known
     * @return the best name available, never {@code null}
     */
    static String label(ModelsDevProvider provider, ProviderConnector connector, String providerId) {
        if (provider != null && provider.getName() != null) {
            return provider.getName();
        }
        return connector != null ? connector.getDisplayName() : providerId;
    }

    /**
     * Lists one provider's models.
     *
     * <p>A provider is worth listing when either source knows it: the catalog, or a registered
     * connector. Requiring the catalog alone made every connector it does not carry look like a
     * misspelling -- "Unknown provider: commandcode" for a provider the tool could reach, was
     * authenticated against, and would happily have run a completion on.</p>
     *
     * @param catalog    the models.dev catalog
     * @param providerId the provider named
     * @return the exit code
     */
    int printProviderModels(ModelCatalog catalog, String providerId) {
        ModelsDevProvider provider  = catalog.getProvider(providerId);
        ProviderConnector connector = support.connector(providerId);
        if (provider == null && connector == null) {
            OutputFormatter.printError("Unknown provider: " + providerId);
            OutputFormatter.printInfo("Run '" + CommandUsage.prefix() + "models providers' to see "
                    + "connectors, or '" + CommandUsage.prefix() + "models' for the catalog summary.");
            return 1;
        }
        // The guard above is an OR, so it proves at least one of the two is present -- not that
        // this one is. A catalog entry with no "name" (the field is deserialized straight from
        // models.dev and only the id is backfilled) and no local connector sent this straight into
        // a null dereference, so `models <id>` threw instead of listing.
        String label = label(provider, connector, providerId);
        List<ModelsDevModel> models = (connector != null)
                ? support.models(connector)
                : new ArrayList<>(provider.getModels().values());
        if (models.isEmpty()) {
            OutputFormatter.printHeader(label + " (no models)");
            OutputFormatter.printInfo("Neither the catalog nor the provider named a model. A "
                    + "provider that authenticates its model list cannot be asked without a key: "
                    + "run '" + CommandUsage.prefix() + "login " + providerId + "' first.");
            return 0;
        }
        printModelTable(label, models, providerId);
        return 0;
    }

    private static void printModelTable(String label, List<ModelsDevModel> models, String providerId) {
        OutputFormatter.printHeader(label + " (" + models.size()
                                    + (models.size() == 1 ? " model)" : " models)"));
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[] {"Model", "Name", "Context"});
        for (ModelsDevModel m : models) {
            rows.add(new String[] {
                    m.getId(),
                    m.getName() != null ? m.getName() : "",
                    (contextLabel(m) + statusLabel(m)).trim()});
        }
        OutputFormatter.printTableWithHeader(rows);
        // A table of seventy-one ids ended here, and nothing on screen said what to type next.
        OutputFormatter.printInfo("Use one of these with: " + CommandUsage.prefix()
                                  + "models use " + providerId + " <model>");
    }

    /**
     * Searches every model the tool can reach.
     *
     * <h2>Why the catalogue is not the whole search</h2>
     *
     * <p>A connector that publishes its own model list is not in the catalogue, so searching the
     * catalogue alone searched everything except the providers the user had configured.
     * {@code models find sonnet} returned three Claude models from gateways the user had never
     * heard of and none from the one they were authenticated against.</p>
     *
     * @param catalog  the models.dev catalog
     * @param registry the connectors
     * @param query    the text searched for
     * @return the exit code
     */
    int search(ModelCatalog catalog, ProviderRegistry registry, String query) {
        List<String[]> rows = matchingRows(catalog, registry, query.toLowerCase(Locale.ROOT));
        int matches = rows.size() - 1;

        OutputFormatter.printHeader("Models matching '" + query + "'");
        if (matches == 0) {
            OutputFormatter.printInfo("No models matched.");
            return 0;
        }
        OutputFormatter.printTableWithHeader(rows);
        OutputFormatter.printInfo(matches + (matches == 1 ? " model matched." : " models matched.")
                                  + " Use one with: " + CommandUsage.prefix()
                                  + "models use <provider> <model>");
        return 0;
    }

    /** The result table of a search, its heading row first. */
    private List<String[]> matchingRows(ModelCatalog catalog, ProviderRegistry registry,
                                        String query) {
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[] {"Provider", "Model", "Context"});
        // A connector the catalogue does not carry is searched through the provider's own list,
        // which is what models <connector> prints. A connector whose plan decides its models is
        // searched through its catalogue entry; see ConnectorSupport.modelsWithoutThePlan.
        Set<String> searched = new HashSet<>();
        for (ProviderConnector c : registry.all()) {
            if (support.listsItsOwnModels(c)) {
                collectMatches(c.getId(), support.modelsWithoutThePlan(c), query, rows);
                searched.add(c.getId());
            }
        }
        for (ModelsDevProvider provider : catalog.getProviders().values()) {
            if (!searched.contains(provider.getId())) {
                collectMatches(provider.getId(), provider.getModels().values(), query, rows);
            }
        }
        return rows;
    }

    /**
     * Adds every model whose id or name contains the query.
     *
     * @param providerId the provider the models belong to
     * @param models     that provider's models
     * @param query      the search text, already lower-cased
     * @param rows       the table being built, appended to in place
     */
    private static void collectMatches(String providerId, Collection<ModelsDevModel> models,
                                       String query, List<String[]> rows) {
        for (ModelsDevModel m : models) {
            String id   = m.getId() != null ? m.getId().toLowerCase(Locale.ROOT) : "";
            String name = m.getName() != null ? m.getName().toLowerCase(Locale.ROOT) : "";
            if (id.contains(query) || name.contains(query)) {
                rows.add(new String[] {providerId, m.getId(), contextLabel(m).trim()});
            }
        }
    }

    private static String contextLabel(ModelsDevModel m) {
        if (m.getLimit() != null && m.getLimit().getContext() > 0) {
            long ctx = m.getLimit().getContext();
            return "ctx=" + (ctx >= 1000 ? (ctx / 1000) + "k" : String.valueOf(ctx));
        }
        return "";
    }

    private static String statusLabel(ModelsDevModel m) {
        return (m.getStatus() != null && !m.getStatus().isBlank()) ? " [" + m.getStatus() + "]" : "";
    }
}
