package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.config.ConfigManager;
import com.eonmux.cadetcoder.config.Configuration;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The input budget every prompt is measured against: the window less the room the reply needs. */
public class PromptBudgetTest {

    private int originalContextTokens;
    private int originalMaxTokens;

    @Before
    public void aSmallKnownWindow() {
        Configuration.AiConfig ai = ConfigManager.getInstance().getConfig().getAi();
        originalContextTokens = ai.getContextTokens();
        originalMaxTokens     = ai.getMaxTokens();
        ai.setContextTokens(4096);
    }

    @After
    public void restoreTheWindow() {
        Configuration.AiConfig ai = ConfigManager.getInstance().getConfig().getAi();
        ai.setContextTokens(originalContextTokens);
        ai.setMaxTokens(originalMaxTokens);
    }

    @Test
    public void theBudgetLeavesRoomForTheResponse() {
        // The window is what the model accepts in total; the generation limit comes out of it.
        int budget = PromptBudget.tokens();

        assertThat(budget).isLessThan(ContextWindow.tokens());
        assertThat(budget).isGreaterThanOrEqualTo(PromptBudget.MINIMUM_TOKENS);
    }

    @Test
    public void roomIsHeldBackEvenWhenNoCeilingWasAsked() {
        // ai.maxTokens is zero by default, meaning no ceiling is sent. Reading that number here
        // would reserve nothing and let the prompt grow into the whole window, leaving the model
        // no room to answer in.
        ConfigManager.getInstance().getConfig().getAi().setMaxTokens(0);

        assertThat(PromptBudget.replyReserveTokens(4096)).isPositive();
    }

    @Test
    public void theReserveNeverClaimsMoreThanHalfTheWindow() {
        // A model whose published output limit is its whole context would otherwise leave the
        // prompt nothing but the floor.
        ConfigManager.getInstance().getConfig().getAi().setMaxTokens(1_000_000);

        assertThat(PromptBudget.replyReserveTokens(4096)).isEqualTo(2048);
    }

    @Test
    public void aCeilingSomebodyAskedForIsTheReserve() {
        ConfigManager.getInstance().getConfig().getAi().setMaxTokens(512);

        assertThat(PromptBudget.replyReserveTokens(100_000)).isEqualTo(512);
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
        PromptBuilder builder = new PromptBuilder("analyze")
                .addCodeFile("Big.java", "int answer = 42; // filler\n".repeat(2_000));

        PromptData built = builder.buildCompletePromptData("analyze this");

        int whole = PromptSize.tokens(SystemPromptProvider.compose(built.getSystemPrompt()))
                    + PromptSize.tokens(built.getUserPrompt());
        assertThat(built.getUserPrompt()).contains("[Content truncated to fit token budget]");
        assertThat(whole)
                .as("the system half and the user half together, within the budget and the note")
                .isLessThanOrEqualTo(PromptBudget.tokens() + 30);
    }
}
