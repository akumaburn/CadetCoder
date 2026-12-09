package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.ContextWindow;
import com.eonmux.cadetcoder.ai.ModelDirectory;
import com.eonmux.cadetcoder.ai.catalog.ModelCatalog;
import com.eonmux.cadetcoder.ai.catalog.ModelsDevModel;
import com.eonmux.cadetcoder.ai.catalog.ModelsDevProvider;
import com.eonmux.cadetcoder.ai.catalog.ProviderModelListing;
import com.eonmux.cadetcoder.ai.providers.ProviderConnector;
import com.eonmux.cadetcoder.ai.providers.ProviderRegistry;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.test.PinnedCatalog;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static com.eonmux.cadetcoder.test.PinnedCatalog.provider;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A GLM connector offers the models its platform says the key may call.
 *
 * <h2>The defect</h2>
 *
 * <p>The connector's models came from the models.dev catalog alone. Z.ai's {@code /models} answered
 * eleven models for a GLM Coding Plan key while the catalog's entry for the plan named seven, and
 * left out {@code glm-5.1}, which the plan serves. {@code models zai-coding-plan} offered the
 * catalog's seven.</p>
 *
 * <h2>What is locked here</h2>
 *
 * <p>That with a key the platform's list decides which models are offered, in the platform's order;
 * that each is described from the catalog, from a related GLM entry when the plan's own entry does
 * not name it; that a model the catalog does not describe at all is still offered by its id; and
 * that without a key the platform is not asked and the catalog answers as before.</p>
 */
public class AplanListsTheModelsItCoversTest {

    /** The id a model listing from a gateway that routes by conversation would carry. */
    private static final Supplier<String> SESSION = () -> "session-under-test";

    private static final String PLAN = "zai-coding-plan";

    private final ProviderConnector connector = new ProviderRegistry().get(PLAN);

    private TestServices      services;
    private TestOutputCapture output;

    @BeforeEach
    public void setUp() {
        services = TestServices.create();
        output   = new TestOutputCapture();
        output.startCapture();
    }

    @AfterEach
    public void tearDown() {
        output.stopCapture();
    }

    private AiConfig ai() {
        return services.settings().getAi();
    }

    @Test
    public void withAKeyThePlatformsListDecidesAndTheCatalogDescribes() {
        ai().saveProviderApiKey(PLAN, "0f1e2d3c4b5a69788796a5b4c3d2e1f0.Ab12Cd34Ef56Gh78");

        ConnectorSupport support = supportOver(Map.of(
                PLAN, provider(model("glm-4.7", "GLM-4.7", 204_800)),
                "zai", provider(model("glm-5.1", "GLM-5.1", 200_000))),
                listingOf("glm-5.1", "glm-4.7", "glm-9"));

        List<ModelsDevModel> models = support.models(connector);

        assertThat(models).extracting(ModelsDevModel::getId)
                .as("the platform's models, in the platform's order")
                .containsExactly("glm-5.1", "glm-4.7", "glm-9");
        assertThat(models.get(0).getName())
                .as("described from the platform's entry, since the plan's does not name it")
                .isEqualTo("GLM-5.1");
        assertThat(models.get(0).getLimit().getContext()).isEqualTo(200_000L);
        assertThat(models.get(1).getName()).isEqualTo("GLM-4.7");
        assertThat(models.get(2).getName())
                .as("a model nobody describes is still offered, by its id")
                .isEqualTo("glm-9");
    }

    @Test
    public void withoutAKeyThePlatformIsNotAskedAndTheCatalogAnswers() {
        ai().forgetProviderApiKey(PLAN);

        ProviderModelListing listing = listingOf("glm-5.1");
        ConnectorSupport     support = supportOver(Map.of(
                PLAN, provider(model("glm-4.7", "GLM-4.7", 204_800))), listing);

        List<ModelsDevModel> models = support.models(connector);

        // The environment may hold a key on a developer's machine, so the assertion is on what
        // was offered only when nothing was asked.
        if (System.getenv("ZAI_API_KEY") == null && System.getenv("ZHIPU_API_KEY") == null) {
            verify(listing, never()).fetch(any(), any(), any());
            assertThat(models).extracting(ModelsDevModel::getId).containsExactly("glm-4.7");
        }
    }

    @Test
    public void aPlansModelIsDescribedByItsPlatformsEntryWhereverItIsLookedUp() {
        ModelCatalog catalog = PinnedCatalog.of(baseDir(), Map.of(
                PLAN, provider(model("glm-4.7", "GLM-4.7", 204_800)),
                "zai", provider(model("glm-5.1", "GLM-5.1", 200_000))));

        // The context window and the image check ask this, not the model list.
        assertThat(catalog.findServedModel(PLAN, "glm-5.1"))
                .isNotNull()
                .satisfies(m -> assertThat(m.getLimit().getContext()).isEqualTo(200_000L));
        assertThat(catalog.findServedModel("groq", "glm-5.1"))
                .as("a connector with no related entries is not described by somebody else's")
                .isNull();
    }

    @Test
    public void aModelListedInAnotherLetterCaseKeepsEverythingTheCatalogSaysAboutIt() {
        ai().saveProviderApiKey(PLAN, "0f1e2d3c4b5a69788796a5b4c3d2e1f0.Ab12Cd34Ef56Gh78");
        ModelsDevModel described = model("glm-5.1", "GLM-5.1", 200_000);
        described.setToolCall(true);
        described.setReasoning(true);
        ModelsDevModel.Cost cost = new ModelsDevModel.Cost();
        cost.setInput(1.4);
        described.setCost(cost);

        ConnectorSupport support = supportOver(Map.of(PLAN, provider(described)),
                                               listingOf("GLM-5.1"));

        ModelsDevModel offered = support.models(connector).get(0);

        assertThat(offered.getId())
                .as("the platform's spelling, which is what a request sends back")
                .isEqualTo("GLM-5.1");
        assertThat(offered.isToolCall()).isTrue();
        assertThat(offered.isReasoning()).isTrue();
        assertThat(offered.getCost().getInput()).isEqualTo(1.4);
        assertThat(offered.getLimit().getContext()).isEqualTo(200_000L);
    }

    @Test
    public void aRelatedEntryIsFoundWhateverTheLetterCase() {
        ModelCatalog catalog = PinnedCatalog.of(baseDir(), Map.of(
                PLAN, provider(model("glm-4.7", "GLM-4.7", 204_800)),
                "zai", provider(model("glm-5.1", "GLM-5.1", 200_000))));

        assertThat(catalog.findServedModel(PLAN, "GLM-5.1"))
                .isNotNull()
                .satisfies(m -> assertThat(m.getLimit().getContext()).isEqualTo(200_000L));
    }

    @Test
    public void aListOfEveryConnectorDoesNotAskThePlatform() {
        // The four GLM connectors can share one key variable. A table or a search of every
        // connector would send a key for one platform to the other platform's host, so those read
        // the catalog and only a list of the one connector asks the platform.
        ai().saveProviderApiKey(PLAN, "0f1e2d3c4b5a69788796a5b4c3d2e1f0.Ab12Cd34Ef56Gh78");

        ProviderModelListing listing   = listingOf("glm-5.1");
        ModelDirectory       directory = directory(Map.of(
                PLAN, provider(model("glm-4.7", "GLM-4.7", 204_800))), listing);
        ModelsCommand        models    = new ModelsCommand(new ProviderSettings(
                services.services().config(), SESSION, directory, services.completions()));

        models.execute(new String[] {});
        models.execute(new String[] {"find", "glm"});

        verify(listing, never()).fetch(thePlan(), any(), any());
        verify(listing, never()).fetchForEveryConnector(thePlan(), any(), any());
    }

    // ------------------------------------------------------------------ fixtures

    /** The directory under the test's services, which holds the pinned catalog. */
    private Path baseDir() {
        return services.services().baseDir();
    }

    /**
     * The connectors of a catalog of these entries alone, whose providers list their models as
     * {@code listing} says.
     */
    private ConnectorSupport supportOver(Map<String, ModelsDevProvider> entries,
                                         ProviderModelListing listing) {
        return new ConnectorSupport(ai(), SESSION, directory(entries, listing));
    }

    private ModelDirectory directory(Map<String, ModelsDevProvider> entries,
                                     ProviderModelListing listing) {
        ModelCatalog catalog = PinnedCatalog.of(baseDir(), entries);
        return new ModelDirectory(new ProviderRegistry(), catalog, listing,
                                  new ContextWindow(catalog));
    }

    /**
     * A listing that asks no platform: the plan's answers its model list with these ids, and every
     * other connector lists nothing.
     */
    private static ProviderModelListing listingOf(String... ids) {
        ProviderModelListing listing = mock(ProviderModelListing.class);
        when(listing.fetch(thePlan(), any(), any()))
                .thenReturn(Arrays.stream(ids).map(id -> model(id, id, 0)).toList());
        return listing;
    }

    /**
     * The plan's connector as a listing is asked of it: a copy put in the run's session, so it is
     * matched by its id rather than as the registry's own instance.
     */
    private static ProviderConnector thePlan() {
        return argThat(c -> c != null && PLAN.equals(c.getId()));
    }

    private static ModelsDevModel model(String id, String name, long context) {
        ModelsDevModel model = new ModelsDevModel();
        model.setId(id);
        model.setName(name);
        if (context > 0) {
            ModelsDevModel.Limit limit = new ModelsDevModel.Limit();
            limit.setContext(context);
            model.setLimit(limit);
        }
        return model;
    }
}
