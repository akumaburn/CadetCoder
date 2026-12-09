package com.eonmux.cadetcoder.test;

import com.eonmux.cadetcoder.ai.ContextWindow;
import com.eonmux.cadetcoder.ai.OutputWindow;
import com.eonmux.cadetcoder.ai.PromptBudget;
import com.eonmux.cadetcoder.ai.PromptSize;
import com.eonmux.cadetcoder.ai.catalog.ModelCatalog;
import com.eonmux.cadetcoder.ai.metrics.TokenCalibration;
import com.eonmux.cadetcoder.ai.catalog.ModelsDevModel;
import com.eonmux.cadetcoder.ai.catalog.ModelsDevProvider;
import com.eonmux.cadetcoder.ai.providers.ProviderRegistry;
import com.eonmux.cadetcoder.testing.TestClock;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A model catalog that holds only the entries a test names.
 *
 * <p>The real catalog comes from models.dev, or from the copy of it cached on the machine. Its
 * entries change: models.dev removes a retired model, and a test that asserts on that model's
 * entry then fails for a reason that has nothing to do with the code under test. A test that
 * depends on what the catalog says about a model states the entry here.</p>
 *
 * <p>The entries are written where the catalog keeps its copy of models.dev, under the base
 * directory, so the real catalog reads them as it reads that copy, and every lookup stays the real
 * one. A catalog reads its copy once, so the entries are pinned before anything asks it.</p>
 */
public final class PinnedCatalog {

    private static final ObjectMapper JSON = new ObjectMapper();

    private PinnedCatalog() {
    }

    /**
     * A catalog over the entries given.
     *
     * @param baseDir   a directory of the test's own, which the catalog keeps its copy in
     * @param providers the catalog's providers, keyed by provider id
     * @return a new catalog, reading only those entries
     */
    public static ModelCatalog of(Path baseDir, Map<String, ModelsDevProvider> providers) {
        pin(baseDir, providers);
        // The catalog's clock stands at the moment the entries were written, so they are fresh.
        try {
            Instant written = Files.getLastModifiedTime(copyUnder(baseDir)).toInstant();
            return new ModelCatalog(() -> baseDir, new ProviderRegistry(), TestClock.at(written));
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
    }

    /**
     * The prompt budget of the models a catalog describes, measured with ratios no provider has
     * counted.
     *
     * <p>A test's own: a run shares one calibration and one pair of windows through its services,
     * so its budget learns from provider counts and announces a window once.</p>
     *
     * @param catalog what the providers publish about their models
     * @return the budget, over windows and ratios of its own
     */
    public static PromptBudget budgetOver(ModelCatalog catalog) {
        return new PromptBudget(new ContextWindow(catalog), new OutputWindow(catalog),
                                new PromptSize(new TokenCalibration()));
    }

    /** @return where a catalog over {@code baseDir} reads its copy of models.dev */
    private static Path copyUnder(Path baseDir) {
        return baseDir.resolve("cache").resolve("models.json");
    }

    /**
     * Puts the entries given where a catalog over {@code baseDir} reads its copy of models.dev,
     * for a catalog the services build over their base directory.
     *
     * @param baseDir   the base directory the catalog is built over
     * @param providers the catalog's providers, keyed by provider id
     */
    public static void pin(Path baseDir, Map<String, ModelsDevProvider> providers) {
        Map<String, ModelsDevProvider> keyed = new LinkedHashMap<>();
        providers.forEach((id, provider) -> {
            provider.setId(id);
            keyed.put(id, provider);
        });
        Path copy = copyUnder(baseDir);
        try {
            Files.createDirectories(copy.getParent());
            Files.writeString(copy, JSON.writeValueAsString(keyed), StandardCharsets.UTF_8);
        } catch (JsonProcessingException unwritable) {
            throw new IllegalArgumentException("the entries cannot be written as models.dev's",
                                               unwritable);
        } catch (IOException unwritable) {
            throw new UncheckedIOException(unwritable);
        }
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
}
