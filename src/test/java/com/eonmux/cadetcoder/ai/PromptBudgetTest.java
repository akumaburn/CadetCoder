package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.config.ContextConfig;
import com.eonmux.cadetcoder.test.PinnedCatalog;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The input budget every prompt is measured against: the window less the room the reply needs. */
public class PromptBudgetTest {

    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    private final AiConfig ai = new AiConfig();

    private PromptBudget budget;

    @Before
    public void aSmallKnownWindow() {
        ai.setContextTokens(4096);
        // The catalog describes no model: the window is the one set here, and the room a reply
        // needs is either the ceiling a test asks for or the one assumed for an unknown model.
        budget = PinnedCatalog.budgetOver(PinnedCatalog.of(home.getRoot().toPath(), Map.of()));
    }

    @Test
    public void theBudgetLeavesRoomForTheResponse() {
        // The window is what the model accepts in total; the generation limit comes out of it.
        int tokens = budget.tokens(ai);

        assertThat(tokens).isLessThan(budget.window().tokens(ai));
        assertThat(tokens).isGreaterThanOrEqualTo(PromptBudget.MINIMUM_TOKENS);
    }

    @Test
    public void roomIsHeldBackEvenWhenNoCeilingWasAsked() {
        // ai.maxTokens is zero by default, meaning no ceiling is sent. Reading that number here
        // would reserve nothing and let the prompt grow into the whole window, leaving the model
        // no room to answer in.
        ai.setMaxTokens(0);

        assertThat(budget.replyReserveTokens(4096, ai)).isPositive();
    }

    @Test
    public void theReserveNeverClaimsMoreThanHalfTheWindow() {
        // A model whose published output limit is its whole context would otherwise leave the
        // prompt nothing but the floor.
        ai.setMaxTokens(1_000_000);

        assertThat(budget.replyReserveTokens(4096, ai)).isEqualTo(2048);
    }

    @Test
    public void aCeilingSomebodyAskedForIsTheReserve() {
        ai.setMaxTokens(512);

        assertThat(budget.replyReserveTokens(100_000, ai)).isEqualTo(512);
    }

    /**
     * A prompt built for one request fits the same budget the loops measure against.
     *
     * <p><b>The defect</b>: the builder measured against the whole window less 500 tokens, which
     * were meant to cover both the system half and the reply. The principles alone are larger than
     * that, and the reply may be thousands of tokens, so a prompt cut to fit was still too large to
     * send.</p>
     */
    @Test
    public void apromptBuilderCutsTheWholePromptToTheSharedBudget() {
        TestServices   services = TestServices.create();
        ModelAccess    model    = new ModelAccess(ai, services.completions(),
                                                  services.model().prompts(), budget);
        PromptSettings settings = new PromptSettings(model, new ContextConfig(),
                                                     services.project());
        PromptBuilder  builder  = new PromptBuilder("analyze", settings)
                .addCodeFile("Big.java", "int answer = 42; // filler\n".repeat(2_000));

        PromptData built = builder.buildCompletePromptData("analyze this");

        int whole = budget.size().tokens(ai, model.principles().compose(built.getSystemPrompt()))
                    + budget.size().tokens(ai, built.getUserPrompt());
        assertThat(built.getUserPrompt()).contains("[Content truncated to fit token budget]");
        assertThat(whole)
                .as("the system half and the user half together, within the budget and the note")
                .isLessThanOrEqualTo(budget.tokens(ai) + 30);
    }
}
