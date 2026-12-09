package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.ai.catalog.ModelCatalog;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.test.PinnedCatalog;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.Map;

import static com.eonmux.cadetcoder.test.PinnedCatalog.model;
import static com.eonmux.cadetcoder.test.PinnedCatalog.provider;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Resolving how many tokens the model can produce.
 *
 * <p>No ceiling is sent on the wire by default, so this number is not the request's limit. Two
 * callers still need it: the compactor holds room back in the input window for a reply, and the
 * Anthropic Messages wire requires a number it cannot omit.</p>
 *
 * <h2>Why a gateway's model is asked about as the vendor's</h2>
 *
 * <p>The catalog is keyed by the provider that serves a model, and it does not list gateways. A
 * gateway reselling Claude is a provider of its own, so the lookup for the ceiling the Messages wire
 * must send missed on every request such a gateway made, and 4,096 went out to a model that can
 * write sixteen times that: answers stopped mid-sentence with nothing on screen to say why. The
 * vendor whose protocol the wire speaks publishes the real ceiling, so it is asked about the same
 * model, including under the {@code vendor/model} spelling gateways use.</p>
 */
public class OutputWindowTest {

    /** A model the catalog lists under {@code anthropic}. */
    private static final String CLAUDE = "claude-sonnet-4-5";

    /** What the catalog publishes as {@link #CLAUDE}'s output ceiling. */
    private static final int PUBLISHED_CEILING = 64_000;

    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    private final AiConfig ai = new AiConfig();

    private ContextWindow windows;
    private OutputWindow  outputs;

    /**
     * What the catalog says about the model these tests name, pinned: models.dev retires models,
     * and what is under test is how the published ceiling is found, not which ceiling models.dev
     * publishes today.
     */
    @Before
    public void pinTheCatalog() {
        ModelCatalog catalog = PinnedCatalog.of(home.getRoot().toPath(), Map.of(
                "anthropic", provider(model(CLAUDE, 200_000, PUBLISHED_CEILING))));
        windows = new ContextWindow(catalog);
        outputs = new OutputWindow(catalog);
    }

    private AiConfig ai() {
        return ai;
    }

    @Test
    public void aCeilingSomebodyAskedForWins() {
        ai().setMaxTokens(1234);

        assertThat(outputs.tokens(ai)).isEqualTo(1234);
    }

    @Test
    public void noCeilingResolvesToSomethingUsable() {
        ai().setMaxTokens(0);

        // Zero means no ceiling is sent. It must not mean "reserve nothing" to the callers that
        // need a number, so this always answers with a positive figure.
        assertThat(outputs.tokens(ai)).isPositive();
    }

    @Test
    public void anUncataloguedModelFallsBackRatherThanReportingNothing() {
        assertThat(outputs.publishedOutput("not-a-provider", "not-a-model")).isZero();
        assertThat(outputs.publishedOutput(null, null)).isZero();
        assertThat(outputs.publishedOutput("", "")).isZero();

        assertThat(outputs.forModel("not-a-provider", "not-a-model"))
                .isEqualTo(OutputWindow.DEFAULT_TOKENS);
    }

    @Test
    public void theAssumedLimitIsAcceptedByEveryProvider() {
        // Sent verbatim by the Anthropic wire for a model the catalog does not describe, so it has
        // to be a number no model refuses. 4,096 is the whole allowance of the smallest Claude
        // models and well under what every other provider permits.
        assertThat(OutputWindow.DEFAULT_TOKENS).isEqualTo(4096);
    }

    @Test
    public void aCataloguedModelUsesItsPublishedLimit() {
        ai().setProvider("anthropic");
        ai().setModel(CLAUDE);
        ai().setMaxTokens(0);

        assertThat(outputs.tokens(ai)).isEqualTo(PUBLISHED_CEILING);
    }

    // ------------------------------------------------------- the ceiling a wire must send

    @Test
    public void agatewaysClaudeGetsTheCeilingClaudeHas() {
        assertThat(outputs.forRequiredCeiling("anthropic", CLAUDE, "anthropic"))
                .as("the vendor's own door")
                .isEqualTo(PUBLISHED_CEILING);
        assertThat(outputs.forRequiredCeiling("commandcode", CLAUDE, "anthropic"))
                .as("the same model reached through a door the catalog does not list")
                .isEqualTo(PUBLISHED_CEILING);
    }

    @Test
    public void agatewayThatQualifiesTheModelIdIsStillUnderstood() {
        assertThat(outputs.forRequiredCeiling("openrouter", "anthropic/" + CLAUDE, "anthropic"))
                .isEqualTo(PUBLISHED_CEILING);
        assertThat(outputs.forRequiredCeiling("acme-gateway", "claude/" + CLAUDE, "anthropic"))
                .as("a qualifier that names no catalogued provider is read past to the model")
                .isEqualTo(PUBLISHED_CEILING);
    }

    @Test
    public void aModelNothingKnowsAnythingAboutStillGetsAusableNumber() {
        assertThat(outputs.forRequiredCeiling("acme", "a-model-no-catalog-knows", "anthropic"))
                .as("the field is required, so some number has to go out")
                .isEqualTo(OutputWindow.DEFAULT_TOKENS);
    }

    /**
     * A ceiling nobody asked for and nobody was told about is indistinguishable, from the outside,
     * from a model that simply stops writing. The wire requires a number, so one is sent -- but the
     * line names the model and the setting that replaces the guess.
     */
    @Test
    public void anAssumedCeilingIsSaidOutLoud() {
        ai().setMaxTokens(0);
        TestOutputCapture console = new TestOutputCapture();
        try {
            outputs.forRequiredCeiling("acme", "a-model-no-catalog-knows", "anthropic");
        } finally {
            console.restore();
        }

        assertThat(console.getAllOutput())
                .contains("a-model-no-catalog-knows")
                .contains("ai.maxTokens");
    }

    @Test
    public void theSameAssumptionIsNotAnnouncedOnEveryRequest() {
        ai().setMaxTokens(0);
        outputs.forRequiredCeiling("acme", "a-model-no-catalog-knows", "anthropic");

        TestOutputCapture console = new TestOutputCapture();
        try {
            outputs.forRequiredCeiling("acme", "a-model-no-catalog-knows", "anthropic");
        } finally {
            console.restore();
        }

        assertThat(console.getAllOutput())
                .as("one line about the model, not one per turn of a long run")
                .doesNotContain("a-model-no-catalog-knows");
    }

    @Test
    public void theOutputLimitIsNotTheInputWindow() {
        ai().setMaxTokens(0);

        // The two are unrelated numbers. A model that accepts 200,000 tokens and returns 8,000 is
        // ordinary, so one field cannot answer both questions.
        assertThat(outputs.tokens(ai)).isLessThanOrEqualTo(windows.tokens(ai));
    }
}
