package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.ai.catalog.ModelCatalog;
import com.eonmux.cadetcoder.ai.catalog.ProviderModelListing;
import com.eonmux.cadetcoder.ai.providers.ProviderRegistry;

import java.util.Objects;

/**
 * What is known of the providers this tool can call and the models they serve: the connectors, the
 * catalogue the providers publish, what each provider lists of its own models, and the input
 * windows that follow from them.
 *
 * <p>Immutable as a holder; thread-safe as its parts are.</p>
 *
 * @param providers the connectors this tool knows how to call
 * @param catalog   what the providers publish about their models
 * @param listings  what each provider says it serves, asked once per key
 * @param windows   how many tokens each model accepts
 */
public record ModelDirectory(ProviderRegistry providers, ModelCatalog catalog,
                             ProviderModelListing listings, ContextWindow windows) {

    /**
     * Refuses a missing part, which the first listing would otherwise fail on.
     *
     * @param providers the connectors
     * @param catalog   the catalogue
     * @param listings  what each provider says it serves
     * @param windows   how many tokens each model accepts
     */
    public ModelDirectory {
        Objects.requireNonNull(providers, "providers");
        Objects.requireNonNull(catalog, "catalog");
        Objects.requireNonNull(listings, "listings");
        Objects.requireNonNull(windows, "windows");
    }
}
