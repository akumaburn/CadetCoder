package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.test.PinnedCatalog;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.Map;

import static com.eonmux.cadetcoder.test.PinnedCatalog.model;
import static com.eonmux.cadetcoder.test.PinnedCatalog.provider;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Resolving how many tokens the model can take as input.
 *
 * <p>Distinct from {@code ai.maxTokens}, which is how many it may generate. One field answered both
 * questions, so the space available for a prompt was whatever the completion limit happened to be.</p>
 *
 * <h2>Why a gateway's model is looked up three ways</h2>
 *
 * <p>The catalog is keyed by the provider that serves a model, and it does not list gateways. A
 * model reached through one was therefore unknown, and every prompt was measured against the
 * fallback: a model with a million-token window was worked to eight thousand, and the first
 * request of a fresh session came back "cannot make this request fit" by about four thousand
 * tokens. The vendor named in the model id publishes the real figure, so it is asked. When the
 * prefix is a brand rather than a provider id, as {@code z-ai/glm-5.3-flash} is, that misses too,
 * and the model's own name is looked up across the catalog instead.</p>
 */
public class ContextWindowTest {

    /** The window the catalog publishes for {@code deepseek-v4-flash}. */
    private static final int DEEPSEEK_WINDOW = 1_000_000;

    /** The window most of the providers listing {@code glm-5.3-flash} publish for it. */
    private static final int GLM_WINDOW = 1_048_576;

    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    private final AiConfig ai = new AiConfig();

    private ContextWindow windows;

    /**
     * What the catalog says about the models these tests name, pinned: models.dev retires models
     * and revises windows, and what is under test is how the published figure is found, not
     * which figure models.dev publishes today.
     */
    @Before
    public void pinTheCatalog() {
        windows = new ContextWindow(PinnedCatalog.of(home.getRoot().toPath(), Map.of(
                "deepseek", provider(model("deepseek-v4-flash", DEEPSEEK_WINDOW, 384_000)),
                // glm-5.3-flash as three providers list it, under ids that share only the
                // model's own name; one of them publishes a shortened variant's window.
                "zai", provider(model("glm-5.3-flash", GLM_WINDOW, 131_072)),
                "openrouter", provider(model("z-ai/glm-5.3-flash", GLM_WINDOW, 131_072)),
                "chutes", provider(model("zai-org/GLM-5.3-Flash", 202_752, 131_072)))));
    }

    private AiConfig ai() {
        return ai;
    }

    @Test
    public void anExplicitSettingWins() {
        ai().setContextTokens(123_456);

        assertThat(windows.tokens(ai)).isEqualTo(123_456);
    }

    @Test
    public void zeroMeansResolveItAutomatically() {
        ai().setContextTokens(0);

        // Whatever it resolves to, it must be usable: positive, and not the old completion limit
        // masquerading as an input budget.
        assertThat(windows.tokens(ai)).isPositive();
        assertThat(windows.tokens(ai)).isGreaterThanOrEqualTo(ContextWindow.DEFAULT_TOKENS);
    }

    @Test
    public void anUncataloguedEndpointFallsBackRatherThanReportingNothing() {
        assertThat(windows.publishedContext("not-a-provider", "not-a-model")).isZero();
        assertThat(windows.publishedContext(null, null)).isZero();
        assertThat(windows.publishedContext("", "")).isZero();
    }

    @Test
    public void theInputBudgetIsNotTheCompletionLimit() {
        ai().setContextTokens(0);
        int completionLimit = ai().getMaxTokens();

        // The defect this replaced: both numbers came from ai.maxTokens, so a model accepting
        // 200,000 tokens of input was given a prompt budget of 4,096.
        assertThat(windows.tokens(ai)).isNotEqualTo(completionLimit);
    }

    /**
     * A model reached through a gateway no catalog lists keeps the vendor's own window.
     *
     * <p>The chain: the pair is unknown, so the vendor named in the model id is asked, and the
     * entry it answers with is the very entry a direct lookup of the same model reads -- which is
     * why the two must come out equal whatever figure the catalog carries.</p>
     *
     * <p>A gateway the catalog does list is answered by its own entry, which publishes the cap that
     * gateway enforces, as the documented order of resolution says. The gateway below is spelled
     * so that no catalog is expected to list it, which is the case this test is about.</p>
     */
    @Test
    public void amodelReachedThroughAgatewayKeepsItsOwnWindow() {
        int direct = windows.publishedContext("deepseek", "deepseek-v4-flash");
        assertThat(direct).as("the catalog publishes this model's window").isEqualTo(DEEPSEEK_WINDOW);

        assertThat(windows.publishedContext("no-catalog-lists-this-gateway",
                                                  "deepseek/deepseek-v4-flash"))
                .as("the same model, reached through a gateway the catalog has never heard of")
                .isEqualTo(direct);
    }

    @Test
    public void thespellingOfTheProviderAndModelIsNotWhatDecidesIt() {
        assertThat(windows.publishedContext("DeepSeek", "DeepSeek-V4-Flash"))
                .isEqualTo(windows.publishedContext("deepseek", "deepseek-v4-flash"));
    }

    @Test
    public void amodelNobodyPublishesStillFallsBack() {
        assertThat(windows.publishedContext("commandcode", "acme/private-model-9"))
                .as("a gateway's own model is not in any catalog, and that is not an error")
                .isZero();
    }

    @Test
    public void aCataloguedModelUsesItsPublishedWindow() {
        // Every model the catalog describes carries a context length; whichever one is configured,
        // the published figure is what a zero setting resolves to.
        ai().setProvider("deepseek");
        ai().setModel("deepseek-v4-flash");
        ai().setContextTokens(0);

        assertThat(windows.tokens(ai)).isEqualTo(DEEPSEEK_WINDOW);
    }

    /**
     * A pair the catalog publishes nothing for still gets the model's real window.
     *
     * <p>{@code commandcode} serving {@code z-ai/glm-5.3-flash} is the case this covers.
     * {@code commandcode} is a gateway, so it is not in the catalog, and {@code z-ai} is a
     * vendor's brand rather than a provider id, so asking the vendor misses too. The model's own
     * name is in the catalog once per provider serving it, which is where the window comes from;
     * where those providers disagree, the window most of them publish is the one taken.</p>
     */
    @Test
    public void awindowNoProviderOfThisPairPublishesIsFoundUnderTheModelsName() {
        assertThat(windows.publishedContext("commandcode", "z-ai/glm-5.3-flash"))
                .as("neither the gateway nor a vendor called z-ai is in the catalog")
                .isZero();

        ContextWindow.Window resolved = windows.resolvedFor("commandcode", "z-ai/glm-5.3-flash");

        assertThat(resolved.tokens())
                .as("the window the providers of this model publish, not the assumption")
                .isEqualTo(GLM_WINDOW);
        assertThat(resolved.source())
                .contains("glm-5.3-flash")
                .contains("2 of the 3 providers that list it");
    }

    @Test
    public void amodelNoProviderListsAtAllIsStillAssumed() {
        ContextWindow.Window resolved =
                windows.resolvedFor("commandcode", "acme/private-model-9");

        assertThat(resolved.tokens()).isEqualTo(ContextWindow.DEFAULT_TOKENS);
        assertThat(resolved.source()).startsWith("assumed");
    }
}
