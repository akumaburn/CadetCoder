package com.eonmux.cadetcoder.net;

import com.eonmux.cadetcoder.ai.RequestSettings;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.testing.TestClock;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the one wire that cannot be told "no ceiling" sends instead.
 *
 * <h2>The defect</h2>
 *
 * <p>Anthropic's Messages API requires {@code max_tokens}, so this is the one place a number has to
 * be chosen for a user who asked for no limit. The number came from a models.dev lookup keyed on the
 * connector id -- and the connector id is deliberately not always {@code anthropic}: a gateway that
 * resells Claude is its own provider, so that every failure names the provider the user actually
 * configured. models.dev does not list the gateway, so the lookup missed on every single request
 * such a gateway made, and the fallback of 4,096 went out instead. Claude Sonnet 4.5 can write
 * 64,000: answers stopped at a sixteenth of what the model would have produced, with nothing on
 * screen to say a ceiling had been imposed at all.</p>
 *
 * <h2>What is locked here</h2>
 *
 * <p>That the wire asks for the ceiling naming the connector it serves, the model as the request
 * names it, and the vendor whose protocol it speaks -- which is what lets a gateway's Claude be
 * looked up as Claude -- and sends the answer; that a ceiling the user configured is sent without
 * asking; and that a wire told nothing still sends a number every model accepts. Where the answer
 * comes from is the catalog's business and is stood in for here.</p>
 */
class TheCeilingSentWhenNoneWasAskedForIsNotAguessTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String CATALOGUED_MODEL = "claude-sonnet-4-5";

    /** What the stand-in catalog publishes for every model it is asked about. */
    private static final int PUBLISHED_CEILING = 64_000;

    /** Answers as a catalog would for a model it lists, and records each question it is asked. */
    private static final class CatalogStandIn implements RequiredOutputCeiling {

        private final List<List<String>> questions = new ArrayList<>();

        @Override
        public synchronized int forRequiredCeiling(String providerId, String modelId, String vendorId) {
            questions.add(List.of(providerId, modelId, vendorId));
            return PUBLISHED_CEILING;
        }

        synchronized List<List<String>> questions() {
            return List.copyOf(questions);
        }
    }

    private final CatalogStandIn catalog = new CatalogStandIn();

    /** The {@code max_tokens} the Messages wire would send for a provider and model. */
    private int ceilingSentBy(String providerId, String modelId) throws JsonProcessingException {
        return ceilingSentBy(providerId, modelId, OutputBudget.UNLIMITED);
    }

    /** The {@code max_tokens} the Messages wire would send for a request that asked for one. */
    private int ceilingSentBy(String providerId, String modelId, int asked)
            throws JsonProcessingException {
        WireKnowledge wire = new WireKnowledge(SystemPromptOpening.NONE, catalog,
                                               new PromptCachePolicy(), new StreamRefusals());
        return ceilingSentBy(BackendSettings.builder(modelId).providerId(providerId).wire(wire), asked);
    }

    private static int ceilingSentBy(BackendSettings.Builder settings, int asked)
            throws JsonProcessingException {
        AnthropicBackend backend =
                new AnthropicBackend(settings.baseUrl("https://example.invalid").apiKey("key")
                                             .clock(TestClock.standing()).build());
        String json = MAPPER.writeValueAsString(
                backend.buildBody(new PromptData("system", "user"),
                                  0.7f, asked, CacheBreakpoints.NONE));
        return MAPPER.readTree(json).get("max_tokens").asInt();
    }

    @Test
    void agatewaysClaudeGetsTheCeilingClaudeHas() throws Exception {
        assertThat(ceilingSentBy("commandcode", CATALOGUED_MODEL))
                .as("the same model reached through a different door is the same model")
                .isEqualTo(PUBLISHED_CEILING);
        assertThat(catalog.questions())
                .as("the vendor is named, so a connector the catalog does not list is no obstacle")
                .containsExactly(
                        List.of("commandcode", CATALOGUED_MODEL, AnthropicBackend.DEFAULT_PROVIDER_ID));
    }

    @Test
    void agatewayThatQualifiesTheModelIdIsAskedAboutItAsNamed() throws Exception {
        assertThat(ceilingSentBy("openrouter", "anthropic/" + CATALOGUED_MODEL))
                .isEqualTo(PUBLISHED_CEILING);
        assertThat(catalog.questions()).containsExactly(
                List.of("openrouter", "anthropic/" + CATALOGUED_MODEL, AnthropicBackend.DEFAULT_PROVIDER_ID));
    }

    @Test
    void theAnthropicConnectorItselfIsUnaffected() throws Exception {
        assertThat(ceilingSentBy(null, CATALOGUED_MODEL)).isEqualTo(PUBLISHED_CEILING);
        assertThat(catalog.questions()).containsExactly(List.of(
                AnthropicBackend.DEFAULT_PROVIDER_ID, CATALOGUED_MODEL, AnthropicBackend.DEFAULT_PROVIDER_ID));
    }

    @Test
    void aCeilingTheUserConfiguredBeatsAnythingTheCatalogSays() throws Exception {
        AiConfig ai = new Configuration().getAi();
        ai.setMaxTokens(1234);
        int asked = (Integer) RequestSettings.filledIn(Map.of(), ai).get(RequestSettings.MAX_TOKENS);

        assertThat(ceilingSentBy("commandcode", CATALOGUED_MODEL, asked)).isEqualTo(1234);
        assertThat(catalog.questions()).isEmpty();
    }

    @Test
    void aModelNothingKnowsAnythingAboutStillGetsAusableNumber() throws Exception {
        assertThat(ceilingSentBy(BackendSettings.builder("a-model-no-catalog-knows").providerId("acme"),
                                 OutputBudget.UNLIMITED))
                .as("the field is required, so some number has to go out")
                .isEqualTo(OutputBudget.ASSUMED_CEILING);
    }
}
