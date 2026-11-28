package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.PromptData;
import com.eonmux.cadetcoder.config.ConfigManager;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.test.StubbedProvider;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A run that carries on an interrupted one keeps its task through every fold of its transcript.
 *
 * <p>The transcript of such a run opens with what the interrupted run did, so a head counted from
 * the start holds the old run's entries and the new run's task comes after them. The compactor
 * the executor makes for the run has to know where the run's own entries begin. This drives a
 * whole run through the executor, so a wrong count there fails here.</p>
 */
public class AlongRunKeepsItsTaskThroughEveryFoldTest {

    private static final String TASK        = "Rename the parser's entry point to parseAll.";
    private static final String INTERRUPTED = "System: The user interrupted an earlier run here.";
    private static final int    STEPS       = 14;

    private Configuration.CompactionConfig settings;
    private int                            originalContextTokens;
    private int                            originalKeepHead;
    private int                            originalKeepTail;

    @Before
    public void aSmallWindow() {
        settings              = ConfigManager.getInstance().getConfig().getCompaction();
        originalKeepHead      = settings.getKeepHeadEntries();
        originalKeepTail      = settings.getKeepTailEntries();
        originalContextTokens = ConfigManager.getInstance().getConfig().getAi().getContextTokens();
        ConfigManager.getInstance().getConfig().getAi().setContextTokens(8192);
        settings.setKeepHeadEntries(6);
        settings.setKeepTailEntries(9);
        System.setProperty("cadet.interactive", "false");
    }

    @After
    public void restore() {
        settings.setKeepHeadEntries(originalKeepHead);
        settings.setKeepTailEntries(originalKeepTail);
        ConfigManager.getInstance().getConfig().getAi().setContextTokens(originalContextTokens);
        System.clearProperty("cadet.interactive");
    }

    @Test
    public void everyRequestAfterAfoldStillStatesTheTask() {
        String[]         args    = {"carry", "on"};
        IterativeCommand command = Mockito.mock(IterativeCommand.class);
        Mockito.when(command.supportsIterativeExecution(args)).thenReturn(true);
        Mockito.when(command.getInitialPrompt(args)).thenReturn(TASK);
        Mockito.when(command.priorTranscript()).thenReturn(anInterruptedRun());
        AtomicInteger step = new AtomicInteger();
        Mockito.when(command.executeStep(Mockito.any(), Mockito.anyMap(), Mockito.anyString()))
               .thenAnswer(call -> {
                   int at = step.incrementAndGet();
                   if (at >= STEPS) {
                       return IterativeCommand.StepResult.success("done", new HashMap<>());
                   }
                   return new IterativeCommand.StepResult(
                           false, "output of step " + at + " " + "x".repeat(3_000),
                           new HashMap<>(), "Carry on with step " + (at + 1) + ".")
                           .addressedToModel();
               });

        AtomicInteger     reply = new AtomicInteger();
        TestOutputCapture quiet = new TestOutputCapture();
        try (StubbedProvider model = StubbedProvider.answeringWith(
                prompt -> "Working on it, reply " + reply.incrementAndGet() + ".")) {
            new IterativeExecutor().execute(command, args);
            quiet.restore();

            List<String> folded = new ArrayList<>();
            for (PromptData asked : model.asked()) {
                if (asked.getUserPrompt().contains("omitted to stay within")) {
                    folded.add(asked.getUserPrompt());
                }
            }
            assertThat(folded).as("the run has to have been long enough to fold").isNotEmpty();
            assertThat(folded).allSatisfy(prompt -> assertThat(prompt)
                    .contains(INTERRUPTED)
                    .contains("Next prompt: " + TASK));
        } finally {
            quiet.restore();
        }
    }

    /** What an interrupted run did: many entries, then the line that says it was interrupted. */
    private static List<String> anInterruptedRun() {
        List<String> prior = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            prior.add("System: earlier step " + i + " " + "e".repeat(300));
        }
        prior.add(INTERRUPTED);
        return prior;
    }
}
