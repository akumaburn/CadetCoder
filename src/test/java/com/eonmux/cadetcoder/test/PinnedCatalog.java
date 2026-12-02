package com.eonmux.cadetcoder.test;

import com.eonmux.cadetcoder.ai.catalog.ModelCatalog;
import com.eonmux.cadetcoder.ai.catalog.ModelsDevModel;
import com.eonmux.cadetcoder.ai.catalog.ModelsDevProvider;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;

/**
 * A model catalog that holds only the entries a test names, for as long as the test holds it.
 *
 * <p>The real catalog comes from models.dev, or from the copy of it cached on the machine. Its
 * entries change: models.dev removes a retired model, and a test that asserts on that model's
 * entry then fails for a reason that has nothing to do with the code under test. A test that
 * depends on what the catalog says about a model states the entry here.</p>
 *
 * <p>The lookups stay the real ones. Only {@link ModelCatalog#getProviders()} answers from the
 * entries given. The pin applies on the thread that creates it, and {@link #close()} ends it.</p>
 */
public final class PinnedCatalog implements AutoCloseable {

    private final MockedStatic<ModelCatalog> pinned;

    private PinnedCatalog(MockedStatic<ModelCatalog> pinned) {
        this.pinned = pinned;
    }

    /**
     * @param providers the catalog's providers, keyed by provider id
     * @return a pin, to close when the test ends
     */
    public static PinnedCatalog of(Map<String, ModelsDevProvider> providers) {
        Map<String, ModelsDevProvider> keyed = new LinkedHashMap<>();
        providers.forEach((id, provider) -> {
            provider.setId(id);
            keyed.put(id, provider);
        });
        ModelCatalog fake = spy(ModelCatalog.getInstance());
        doReturn(keyed).when(fake).getProviders();
        MockedStatic<ModelCatalog> pinned =
                mockStatic(ModelCatalog.class, Mockito.CALLS_REAL_METHODS);
        pinned.when(ModelCatalog::getInstance).thenReturn(fake);
        return new PinnedCatalog(pinned);
    }

    /**
     * @param models the provider's models
     * @return a provider that serves {@code models}, keyed by their ids
     */
    public static ModelsDevProvider provider(ModelsDevModel... models) {
        Map<String, ModelsDevModel> byId = new LinkedHashMap<>();
        for (ModelsDevModel model : models) {
            byId.put(model.getId(), model);
        }
        ModelsDevProvider provider = new ModelsDevProvider();
        provider.setModels(byId);
        return provider;
    }

    /**
     * @param id          the model's id
     * @param readsImages whether the catalog says the model takes attachments
     * @return a model entry with the id and nothing else but the attachment flag
     */
    public static ModelsDevModel model(String id, boolean readsImages) {
        ModelsDevModel model = new ModelsDevModel();
        model.setId(id);
        model.setName(id);
        model.setAttachment(readsImages);
        return model;
    }

    /**
     * @param id            the model's id
     * @param contextTokens the input window the catalog publishes
     * @param outputTokens  the output ceiling the catalog publishes
     * @return a model entry with the id and the two limits and nothing else
     */
    public static ModelsDevModel model(String id, long contextTokens, long outputTokens) {
        ModelsDevModel       model = model(id, false);
        ModelsDevModel.Limit limit = new ModelsDevModel.Limit();
        limit.setContext(contextTokens);
        limit.setOutput(outputTokens);
        model.setLimit(limit);
        return model;
    }

    @Override
    public void close() {
        pinned.close();
    }
}
