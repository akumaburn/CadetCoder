package com.eonmux.cadetcoder.ai.catalog;

import com.eonmux.cadetcoder.ai.providers.ProviderConnector;
import com.eonmux.cadetcoder.ai.providers.ProviderRegistry;

import java.nio.file.Path;
import java.time.Clock;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * Loads and caches the models.dev catalog &mdash; the same provider/model database
 * that opencode uses. Resolution order mirrors opencode's strategy:
 *
 * <ol>
 *   <li>in-memory cache (loaded once per catalog, and the program builds one for a run);</li>
 *   <li>on-disk cache under {@code &lt;baseDir&gt;/cache/models.json} when still fresh;</li>
 *   <li>live fetch from {@code https://models.dev/api.json} (written back to the disk cache);</li>
 *   <li>a stale disk cache if the fetch fails;</li>
 *   <li>a snapshot bundled in the jar as a last-resort offline fallback.</li>
 * </ol>
 *
 * <p>Thread-safe: the catalog is loaded once under this object's monitor and published through an
 * atomic reference, so readers after the first never wait.</p>
 */
public final class ModelCatalog {

    /** Classpath location of the catalog bundled in the jar. */
    static final String BUNDLED_SNAPSHOT = CatalogSources.BUNDLED_SNAPSHOT;

    private final AtomicReference<Map<String, ModelsDevProvider>> cache = new AtomicReference<>();

    /**
     * Where the disk cache lives: under the base directory the settings name when the catalog is
     * loaded, which a setting can move during a session.
     */
    private final Supplier<Path>   baseDir;

    /** The connectors, which name the related entries a connector's models are described by. */
    private final ProviderRegistry providers;

    /** What the disk cache's age is judged against. */
    private final Clock            clock;

    /**
     * A catalog that loads nothing until it is first asked.
     *
     * @param baseDir   the configured base directory as it stands when asked, which holds the disk
     *                  cache
     * @param providers the connectors this tool knows, which name the catalog entries related to
     *                  their own
     * @param clock     what the disk cache's age is judged against
     */
    public ModelCatalog(Supplier<Path> baseDir, ProviderRegistry providers, Clock clock) {
        this.baseDir   = Objects.requireNonNull(baseDir, "baseDir");
        this.providers = Objects.requireNonNull(providers, "providers");
        this.clock     = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Returns the catalog keyed by provider id, loading it on first access.
     * Never returns null &mdash; falls back to the bundled snapshot.
     *
     * @return the catalog, unmodifiable
     */
    public Map<String, ModelsDevProvider> getProviders() {
        Map<String, ModelsDevProvider> loaded = cache.get();
        return loaded != null ? loaded : loadOnce();
    }

    /** Loads the catalog unless a caller that held the monitor first already has. */
    private synchronized Map<String, ModelsDevProvider> loadOnce() {
        Map<String, ModelsDevProvider> loaded = cache.get();
        if (loaded == null) {
            loaded = CatalogSources.load(baseDir.get(), clock);
            cache.set(loaded);
        }
        return loaded;
    }

    /**
     * @param providerId the provider's catalog id
     * @return its entry, or {@code null} when the catalog does not list it
     */
    public ModelsDevProvider getProvider(String providerId) {
        if (providerId == null) {
            return null;
        }
        return getProviders().get(providerId);
    }

    /**
     * @param providerId the provider's catalog id
     * @param modelId    the model's id under that provider, matched exactly
     * @return the entry, or {@code null} when the provider does not list it
     */
    public ModelsDevModel findModel(String providerId, String modelId) {
        ModelsDevProvider provider = getProvider(providerId);
        if (provider == null || modelId == null) {
            return null;
        }
        return provider.getModels().get(modelId);
    }

    /**
     * The catalog entry for a model, whichever door it is reached through.
     *
     * <h2>Why the provider asked for is not always the provider listed</h2>
     *
     * <p>This catalog is keyed by the provider that serves a model. A gateway reselling other
     * vendors' models is a provider of its own -- {@code commandcode}, deliberately, because that
     * is what a failure has to name -- and models.dev does not list gateways. So every lookup made
     * for a gateway missed, and the caller fell back to an assumption: a model with a
     * million-token window was treated as having eight thousand, and the first anyone heard of it
     * was a request that could not be made to fit.</p>
     *
     * <p>A gateway names the vendor in the model id, as {@code deepseek/deepseek-v4-flash}, so
     * when the gateway itself is not listed the vendor it names is asked about the same model. The
     * model is the same model either way; only the door differs.</p>
     *
     * @param providerId the provider the request goes to
     * @param modelId    the model id as configured
     * @return the entry, or {@code null} when neither the provider nor the vendor lists it
     */
    public ModelsDevModel findServedModel(String providerId, String modelId) {
        ModelsDevModel served = findModel(providerId, modelId);
        if (served != null) {
            return served;
        }
        served = findModel(lowerCased(providerId), lowerCased(modelId));
        if (served != null) {
            return served;
        }
        served = findInRelatedEntries(providerId, modelId);
        if (served != null) {
            return served;
        }
        return findVendorsOwnEntry(modelId);
    }

    /**
     * The entry another catalog provider publishes for a model this connector serves.
     *
     * <p>A connector that lists its models live can offer one its own catalog entry does not name:
     * the provider added it and the catalog has not caught up. The same model is usually listed
     * under a related provider -- the platform a subscription plan belongs to -- and the connector
     * names those; see {@link ProviderConnector#listingModelsLive}.</p>
     *
     * @param providerId the connector the request goes to
     * @param modelId    the model id as configured
     * @return the entry, or {@code null} when no related provider lists it
     */
    private ModelsDevModel findInRelatedEntries(String providerId, String modelId) {
        ProviderConnector connector = providers.get(providerId);
        if (connector == null) {
            return null;
        }
        for (String related : connector.getRelatedCatalogIds()) {
            ModelsDevModel model = findModel(related, modelId);
            if (model == null) {
                model = findModel(related, lowerCased(modelId));
            }
            if (model != null) {
                return model;
            }
        }
        return null;
    }

    /**
     * The entry the vendor named in a {@code vendor/model} id publishes for it.
     *
     * @param modelId the model id as configured
     * @return the entry, or {@code null} when the id names no vendor or the vendor does not list it
     */
    private ModelsDevModel findVendorsOwnEntry(String modelId) {
        if (modelId == null) {
            return null;
        }
        String id    = lowerCased(modelId);
        int    first = id.indexOf('/');
        if (first <= 0 || first == id.length() - 1) {
            return null;
        }
        ModelsDevModel byFirstPart = findModel(id.substring(0, first), id.substring(first + 1));
        if (byFirstPart != null) {
            return byFirstPart;
        }
        // An id of three parts or more, such as `azure/openai/gpt-4o`: the vendor is what stands
        // in front of the model's own name rather than what stands at the front of the id.
        int last = id.lastIndexOf('/');
        return last == first ? null : findModel(id.substring(0, last), id.substring(last + 1));
    }

    /** @return {@code text} lower-cased, or {@code null} when it is null */
    private static String lowerCased(String text) {
        return text == null ? null : text.toLowerCase(Locale.ROOT);
    }

    /** Forces a re-fetch from models.dev, updating the disk and in-memory caches. */
    public synchronized void refresh() {
        cache.set(CatalogSources.loadFetchingFirst(baseDir.get()));
    }
}
