package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.parsing.ActionBlockParser;
import com.eonmux.cadetcoder.ai.ModelAccess;
import com.eonmux.cadetcoder.ai.PromptBudget;
import com.eonmux.cadetcoder.ai.PromptSize;
import com.eonmux.cadetcoder.ai.metrics.TokenCalibration;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.config.CompactionConfig;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.context.ContextEngine;
import com.eonmux.cadetcoder.git.RepositoryContext;
import com.eonmux.cadetcoder.jobs.BackgroundNotices;
import com.eonmux.cadetcoder.jobs.JobRegistry;
import com.eonmux.cadetcoder.net.LLMErrorMapper;
import com.eonmux.cadetcoder.net.ProviderExchange;
import com.eonmux.cadetcoder.test.StubbedProvider;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.testing.TestClock;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.timers.TimerRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.Mockito;

import java.util.HashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The classic agent's prompt carries the output of every action it ran.
 *
 * <h2>The defect</h2>
 *
 * <p>Nothing limited it. Each action's output went into every later prompt, so a long run grew past
 * the model's context window, the provider refused the request, and the run ended.</p>
 *
 * <h2>What is locked here</h2>
 *
 * <p>That once the prompt passes the compaction trigger, the oldest outputs are left out until it
 * is back under the target, and the latest output is always kept; that what was left out stays left
 * out, so the prompt's prefix does not change again on the next step; and that a refusal for length
 * leaves outputs out on the provider's count and asks again.</p>
 */
public class AclassicAgentRunFitsTheContextWindowTest {

    /** Reads an action block in a reply, as the classic loop does. */
    private static final ActionBlockParser BLOCKS = new ActionBlockParser(ManualTicker.standing());

    private static final String LIST_FILES = "ACTION_START\nCOMMAND: ls\nARGS: .\n"
                                             + "REASON: see what is there\nACTION_END";

    private TestOutputCapture              output;
    private AiConfig         ai;
    private CompactionConfig compaction;
    private StubbedProvider                provider;
    private TestServices                   services;
    private TokenCalibration               calibration;
    private PromptBudget                   budget;
    private AgentHistoryFit                fit;

    @Before
    public void setUp() {
        System.setProperty("cadet.interactive", "false");
        provider    = refusingTheThirdRequestForLength();
        services    = TestServices.answeredBy(provider);
        ai          = services.settings().getAi();
        compaction  = services.settings().getCompaction();
        calibration = new TokenCalibration();
        budget      = measuredWith(calibration);
        fit         = new AgentHistoryFit(withBudget(budget), compaction);
        compaction.setEnabled(true);
        output = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
        System.clearProperty("cadet.interactive");
    }

    /**
     * The services' budget, measured with ratios this test teaches, so that what a provider is
     * taken to have counted is stated here rather than learnt from a request.
     */
    private PromptBudget measuredWith(TokenCalibration ratios) {
        PromptBudget windows = services.model().budget();
        return new PromptBudget(windows.window(), windows.output(), new PromptSize(ratios));
    }

    /** The services' model, spending {@code measured} as its prompt budget. */
    private ModelAccess withBudget(PromptBudget measured) {
        ModelAccess model = services.model();
        return new ModelAccess(model.ai(), model.completions(), model.prompts(), measured);
    }

    /**
     * Lists the directory four times and then says the task is done, but refuses the third request
     * the way a vLLM server refuses a prompt longer than the model's window.
     */
    private static StubbedProvider refusingTheThirdRequestForLength() {
        AtomicInteger request = new AtomicInteger();
        return StubbedProvider.answeringWith(asked -> {
            int number = request.incrementAndGet();
            if (number == 3) {
                throw LLMErrorMapper.fromStatus(ProviderExchange.to("local", "qwen", null), 400,
                        "{\"error\":{\"message\":\"This model's maximum context length is 1000000"
                        + " tokens. However, your prompt contains at least 1000001 input"
                        + " tokens.\"}}", null);
            }
            return number < 5 ? LIST_FILES : "TASK COMPLETE: done";
        });
    }

    /** A run that has listed a directory {@code actions} times, each listing {@code chars} long. */
    private static AgentState runWith(int actions, int chars) {
        AgentState state = new AgentState("tidy the notes", 0, ManualTicker.standing());
        for (int i = 0; i < actions; i++) {
            state.addExecutedAction(AgentActions.from(LIST_FILES, BLOCKS), 0,
                                    "listing " + i + "\n" + "notes.md\n".repeat(chars / 9));
        }
        return state;
    }

    /** The run's prompt, with no project context and nothing going beside the run. */
    private static String userPrompt(AgentState state) {
        AgentPrompts.Surroundings around = new AgentPrompts.Surroundings(
                Mockito.mock(ContextEngine.class),
                new RepositoryContext(new Configuration().getGit()),
                new BackgroundNotices(new TimerRegistry(TestClock.standing()), new JobRegistry(ManualTicker.standing())));
        return AgentPrompts.user(state, new HashMap<>(), around);
    }

    @Test
    public void theOldestOutputsAreLeftOutOnceThePromptPassesTheTrigger() {
        ai.setContextTokens(20_000);
        AgentState state = runWith(12, 8_000);

        String note = fit.fit(state, "system", userPrompt(state));

        assertThat(note).isNotNull().contains("left out");
        assertThat(state.outputsLeftOut()).isPositive().isLessThan(12);
        String prompt = userPrompt(state);
        assertThat(prompt).doesNotContain("listing 0").contains("listing 11")
                          .contains(AgentPrompts.LEFT_OUT);
        assertThat(budget.size().tokens(ai, prompt))
                .as("back under the target")
                .isLessThanOrEqualTo((int) (compaction.getTarget() * budget.tokens(ai)));
    }

    @Test
    public void aPromptUnderTheTriggerIsLeftAlone() {
        ai.setContextTokens(1_000_000);
        AgentState state = runWith(12, 8_000);

        assertThat(fit.fit(state, "system", userPrompt(state))).isNull();
        assertThat(state.outputsLeftOut()).isZero();
    }

    /** The model needs the result of what it just did to decide what to do next. */
    @Test
    public void theLatestOutputIsAlwaysKept() {
        ai.setContextTokens(4_096);
        AgentState state = runWith(3, 40_000);

        fit.fit(state, "system", userPrompt(state));

        assertThat(state.outputsLeftOut()).isEqualTo(2);
        assertThat(userPrompt(state)).contains("listing 2");
    }

    @Test
    public void aRefusalLeavesOutputsOutWhateverTheEstimateSays() {
        ai.setContextTokens(1_000_000);
        AgentState state = runWith(4, 8_000);
        calibration.observeAtLeast(PromptSize.configuredModel(ai),
                                   userPrompt(state).length(), 1_000_001);

        assertThat(fit.fitAfterRefusal(state, "system", userPrompt(state)))
                .isNotNull();
        assertThat(state.outputsLeftOut()).isEqualTo(3);
    }

    @Test
    public void nothingIsLeftOutWhenCompactionIsTurnedOff() {
        ai.setContextTokens(20_000);
        compaction.setEnabled(false);
        AgentState state = runWith(12, 8_000);

        assertThat(fit.fit(state, "system", userPrompt(state))).isNull();
        assertThat(state.outputsLeftOut()).isZero();
    }

    @Test
    public void aRunRefusedForLengthLeavesOutputsOutAndAsksAgain() {
        ai.setContextTokens(1_000_000);
        AgentCommand agent = services.agent();
        int exit = new IterativeExecutor(services.conversation())
                .execute(agent, new String[] {"--classic", "-y", "tidy"});

        List<String> prompts = provider.asked().stream()
                                       .map(PromptData::getUserPrompt).toList();
        assertThat(prompts.get(3)).as("asked again with the oldest output left out")
                                  .contains(AgentPrompts.LEFT_OUT);
        assertThat(exit).isZero();
        assertThat(output.getAllOutput())
                .contains("The prompt was too long for the model. Context compacted:");
    }
}
