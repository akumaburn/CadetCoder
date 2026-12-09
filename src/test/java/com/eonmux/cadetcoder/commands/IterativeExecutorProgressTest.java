package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.test.StubbedProvider;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A run that stops making progress has to end.
 *
 * <p>The executor drives eleven commands that never propose an action, so {@link ActionLoopGuard} --
 * which watches actions -- does not apply to them, and there is no iteration ceiling by default.
 * Without a guard of its own, a provider that answers every prompt with the same sentence is
 * re-asked without limit, which against a paid provider is billable.</p>
 */
public class IterativeExecutorProgressTest {

    private TestOutputCapture outputCapture;
    private IterativeCommand  mockCommand;
    private StubbedProvider   model;

    @Before
    public void setUp() {
        outputCapture = new TestOutputCapture();
        mockCommand   = mock(IterativeCommand.class);
        System.setProperty("cadet.interactive", "false");
    }

    @After
    public void tearDown() {
        System.clearProperty("cadet.interactive");
        outputCapture.restore();
    }

    @Test
    public void aProviderThatKeepsRepeatingItselfEndsTheRunInsteadOfBeingAskedForever()
            throws Exception {
        String[] args = neverCompletingCommand();

        int exitCode = executorAnsweredWith("I will look at the code and get back to you.")
                .execute(mockCommand, args);

        assertThat(exitCode).isEqualTo(1);
        assertThat(outputCapture.getAllOutput()).contains("Stopping:")
                                                .contains("did not advance");
        // Bounded, and bounded tightly: a handful of turns, not thousands.
        assertThat(prompts()).hasSizeLessThan(12);
    }

    @Test
    public void theNudgeIsAppendedToTheRequestOnceRepetitionIsSeen() throws Exception {
        String[] args = neverCompletingCommand();

        executorAnsweredWith("the same answer every time").execute(mockCommand, args);

        List<String> nudged = new ArrayList<>();
        for (String prompt : prompts()) {
            if (prompt.contains("repeated the one before it")) {
                nudged.add(prompt);
            }
        }
        assertThat(nudged).as("a repeating provider should have been nudged").isNotEmpty();
    }

    @Test
    public void theNudgeSitsAtTheVeryEndSoTheCachedPrefixSurvives() throws Exception {
        String[] args = neverCompletingCommand();

        executorAnsweredWith("the same answer every time").execute(mockCommand, args);

        for (String prompt : prompts()) {
            int at = prompt.indexOf("repeated the one before it");
            if (at < 0) {
                continue;
            }
            // Everything a provider has already cached comes before it, so only the nudge's own
            // tokens are new. Anywhere else in the prompt it would invalidate the shared prefix.
            // Asserted as "nothing of the conversation follows it" rather than as a position, which
            // would only measure how long the transcript happened to be.
            assertThat(prompt.substring(at))
                    .as("no part of the conversation may follow the nudge")
                    .doesNotContain("Next prompt:")
                    .doesNotContain("System:")
                    .doesNotContain("LLM:");
            String lastLine = prompt.stripTrailing().substring(prompt.stripTrailing().lastIndexOf('\n') + 1);
            assertThat(lastLine)
                    .as("the nudge's unique token is the last thing in the prompt")
                    .startsWith("Request id");
        }
    }

    @Test
    public void theNudgeIsNeverRecordedIntoTheConversationSoItCannotAccumulate() throws Exception {
        String[] args = neverCompletingCommand();

        executorAnsweredWith("the same answer every time").execute(mockCommand, args);

        for (String prompt : prompts()) {
            long occurrences = prompt.split("repeated the one before it", -1).length - 1;
            // If the nudge entered the transcript, every later turn would carry every earlier nudge,
            // the rendered history would stop matching what was actually sent, and the prompt would
            // grow by a nudge per turn for the rest of the run.
            assertThat(occurrences)
                    .as("a prompt should carry at most the nudge for this turn")
                    .isLessThanOrEqualTo(1);
        }
    }

    /** A command whose steps never complete, so only the guard can end the run. */
    private String[] neverCompletingCommand() {
        String[] args = {"analyse"};
        when(mockCommand.supportsIterativeExecution(args)).thenReturn(true);
        when(mockCommand.getInitialPrompt(args)).thenReturn("Analyse the widget");
        when(mockCommand.getIterativeSystemPrompt()).thenReturn("You are analysing a widget.");
        when(mockCommand.executeStep(any(), any(), any()))
                .thenAnswer(invocation -> IterativeCommand.StepResult.continuing("still working", new HashMap<>(), "Keep analysing the widget"));
        return args;
    }

    /**
     * An executor over services whose provider answers everything with the same sentence.
     *
     * @param answer what the provider says to every request
     */
    private IterativeExecutor executorAnsweredWith(String answer) {
        model = StubbedProvider.answering(answer);
        return new IterativeExecutor(TestServices.answeredBy(model).conversation());
    }

    /** @return the user prompt of every request the provider was asked, in order */
    private List<String> prompts() {
        List<String> prompts = new ArrayList<>();
        for (PromptData asked : model.asked()) {
            prompts.add(asked.getUserPrompt());
        }
        return prompts;
    }
}
