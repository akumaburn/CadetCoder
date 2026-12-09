package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.ModelAccess;
import com.eonmux.cadetcoder.ai.PromptBudget;
import com.eonmux.cadetcoder.ai.PromptSize;
import com.eonmux.cadetcoder.ai.metrics.TokenCalibration;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.config.CompactionConfig;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Folding a long run's transcript so it keeps fitting the model's input window. */
public class TranscriptCompactorTest {

    private final TestServices                   services    = TestServices.create();
    /** The ratios prompts are measured with, which a test teaches as a provider's count would. */
    private final TokenCalibration               calibration = new TokenCalibration();
    private final ModelAccess                    model       = measuredWith(calibration);
    private final PromptSize                     size        = model.budget().size();
    private final AiConfig         ai          = model.ai();
    private final CompactionConfig settings    = services.settings().getCompaction();

    @Before
    public void setUp() {
        // A small, explicit window so the thresholds are reached by a transcript a test can write.
        ai.setContextTokens(4096);
        settings.setEnabled(true);
    }

    /** The services' model, measuring its prompts with {@code ratios}. */
    private ModelAccess measuredWith(TokenCalibration ratios) {
        ModelAccess  wired  = services.model();
        PromptBudget budget = wired.budget();
        return new ModelAccess(wired.ai(), wired.completions(), wired.prompts(),
                               new PromptBudget(budget.window(), budget.output(),
                                                new PromptSize(ratios)));
    }

    private TranscriptCompactor compactor() {
        return new TranscriptCompactor(model, settings);
    }

    /** How much of the budget the system half takes in the case that exercises it. */
    private static final double SYSTEM_SHARE = 0.7;

    /** Text of roughly the given estimated size, for sizing a prompt against the real budget. */
    private static String textOfAbout(int tokens) {
        return "w ".repeat(Math.max(1, com.eonmux.cadetcoder.ai.metrics.TokenEstimator.charsFor(tokens) / 2));
    }

    /** A transcript whose entries are large enough to blow the budget. */
    private static List<String> longTranscript(int entries) {
        List<String> t = new ArrayList<>();
        for (int i = 0; i < entries; i++) {
            t.add("System: entry " + i + " " + "x".repeat(2_000));
        }
        return t;
    }

    @Test
    public void aShortRunIsLeftAlone() {
        List<String> transcript = new ArrayList<>(List.of("Next prompt: do the thing"));
        List<String> before     = new ArrayList<>(transcript);

        assertThat(compactor().compactIfNeeded(transcript, "system")).isNull();
        assertThat(transcript).isEqualTo(before);
    }

    @Test
    public void anOverlongRunIsFoldedAndSaysSo() {
        List<String> transcript = longTranscript(40);
        int          before     = TranscriptCompactor.estimateTranscript(transcript, ai, size);

        String result = compactor().compactIfNeeded(transcript, "system");

        assertThat(result).isNotNull().contains("folded").contains("reclaimed");
        assertThat(TranscriptCompactor.estimateTranscript(transcript, ai, size)).isLessThan(before);
    }

    @Test
    public void theHeadIsKeptVerbatimBecauseCachingMatchesALeadingPrefix() {
        List<String> transcript = longTranscript(40);
        String       first      = transcript.get(0);
        String       second     = transcript.get(1);

        compactor().compactIfNeeded(transcript, "system");

        // Folding everything would leave only the system prompt cache-eligible; keeping a head keeps
        // system + head matching, which is the cheapest cache decision available.
        assertThat(transcript.get(0)).isEqualTo(first);
        assertThat(transcript.get(1)).isEqualTo(second);
    }

    @Test
    public void theMostRecentStepsSurvive() {
        List<String> transcript = longTranscript(40);
        String       last       = transcript.get(transcript.size() - 1);

        compactor().compactIfNeeded(transcript, "system");

        assertThat(transcript.get(transcript.size() - 1)).isEqualTo(last);
    }

    @Test
    public void whatWasDroppedIsStatedInTheTranscriptItself() {
        List<String> transcript = longTranscript(40);

        compactor().compactIfNeeded(transcript, "system");

        assertThat(String.join("\n", transcript))
                .contains("omitted to stay within the model's context window");
    }

    /** A transcript past the trigger that still fits the budget: twenty entries, 90% of it. */
    private List<String> transcriptPastTheTriggerThatFits() {
        int          perEntry   = (int) (model.budget().tokens(ai) * 0.9 / 20);
        List<String> transcript = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            transcript.add(textOfAbout(perEntry));
        }
        return transcript;
    }

    @Test
    public void aRunGoingInCirclesIsNotCompactedWhileItsPromptFits() {
        List<String> transcript = transcriptPastTheTriggerThatFits();
        List<String> before     = new ArrayList<>(transcript);

        // Rewriting history under a model that is already repeating itself removes the context that
        // would let it notice it is repeating.
        assertThat(compactor().compactIfItWillNotFit(transcript, "system")).isNull();
        assertThat(transcript).isEqualTo(before);
    }

    /**
     * A prompt over the window is refused, and the refusal ends the run.
     *
     * <p><b>The defect</b>: a run whose model repeated itself was never folded, however large its
     * prompt grew, so the next request went out over the window.</p>
     */
    @Test
    public void aRunGoingInCirclesIsStillFoldedWhenItsPromptWouldNotFit() {
        List<String> transcript = longTranscript(40);

        assertThat(compactor().compactIfItWillNotFit(transcript, "system"))
                .isNotNull()
                .contains("folded");
    }

    /**
     * The prompt is measured in the model's own tokens once its provider has counted one.
     *
     * <p><b>The defect</b>: the prompt was measured at four characters per token whatever the
     * model. A tokenizer that splits text finer reaches the window first, so the trigger was never
     * reached and the provider refused the request.</p>
     */
    @Test
    public void thePromptIsMeasuredWithTheModelsOwnCount() {
        List<String> transcript = transcriptPastTheTriggerThatFits();
        transcript.replaceAll(entry -> entry.substring(0, entry.length() * 2 / 3));
        assertThat(compactor().compactIfNeeded(transcript, "system"))
                .as("at four characters per token it is under the trigger")
                .isNull();

        calibration.observe(PromptSize.configuredModel(ai), 20_000, 10_000);
        assertThat(compactor().compactIfNeeded(transcript, "system"))
                .as("at the two the provider counted it is over the window")
                .isNotNull()
                .contains("folded");
    }

    /** The provider refused the prompt as too long, whatever the estimate made of it. */
    @Test
    public void aRefusalForLengthFoldsAPromptTheEstimateThoughtFits() {
        List<String> transcript = transcriptPastTheTriggerThatFits();
        int          before     = TranscriptCompactor.estimateTranscript(transcript, ai, size);

        String summary = compactor().fitAfterRefusal(transcript, "system");

        assertThat(summary).isNotNull().contains("folded");
        assertThat(TranscriptCompactor.estimateTranscript(transcript, ai, size)).isLessThan(before);
    }

    @Test
    public void aRefusalWithNothingToFoldChangesNothing() {
        settings.setKeepHeadEntries(6);
        settings.setKeepTailEntries(9);
        List<String> transcript = longTranscript(15);
        List<String> before     = new ArrayList<>(transcript);

        assertThat(compactor().fitAfterRefusal(transcript, "system")).isNull();
        assertThat(transcript).isEqualTo(before);
    }

    @Test
    public void aRefusalIsNotFoldedWhenCompactionIsTurnedOff() {
        settings.setEnabled(false);
        List<String> transcript = longTranscript(40);

        assertThat(compactor().fitAfterRefusal(transcript, "system")).isNull();
    }

    @Test
    public void compactionCanBeTurnedOff() {
        settings.setEnabled(false);
        List<String> transcript = longTranscript(40);

        assertThat(compactor().compactIfNeeded(transcript, "system")).isNull();
    }

    /**
     * A run that had nothing to fold is folded once it has grown a middle.
     *
     * <p><b>The defect</b>: a turn with nothing to fold switched compaction off for the rest of the
     * run. A run whose first fifteen entries were large enough to reach the trigger then grew with
     * nothing left to fold it, until the provider refused the request.</p>
     */
    @Test
    public void aRunThatHadNothingToFoldIsFoldedOnceItHasGrown() {
        settings.setKeepHeadEntries(6);
        settings.setKeepTailEntries(9);
        // Fifteen entries is exactly head + tail: there is no middle, so folding cannot reclaim
        // anything, and the transcript is left as it is.
        List<String>        transcript = longTranscript(15);
        List<String>        before     = new ArrayList<>(transcript);
        TranscriptCompactor compactor  = compactor();
        assertThat(compactor.compactIfNeeded(transcript, "system")).isNull();
        assertThat(transcript).isEqualTo(before);

        transcript.addAll(longTranscript(25));

        assertThat(compactor.compactIfNeeded(transcript, "system"))
                .isNotNull()
                .contains("folded");
    }

    /**
     * The budget is for the whole prompt, so the fold has to be too.
     *
     * <p><b>The defect</b>: the trigger was measured against the system prompt plus the transcript
     * and the fold then worked to a limit computed from the transcript alone. The two disagree by
     * exactly the size of the system prompt, so a fold could reach its target, report the tokens it
     * had reclaimed, and hand back a prompt still over the window -- and nothing measured the total
     * again afterwards. The first anybody heard of it was the provider's 400, which is terminal:
     * the retry policy will not repeat it, so the run ends and the task is lost.</p>
     */
    @Test
    public void afoldLeavesRoomForTheSystemPromptItWasMeasuredWith() {
        int    budget = model.budget().tokens(ai);
        String system = textOfAbout((int) (budget * SYSTEM_SHARE));

        // A tail whose entries come to about the old limit -- the target measured against the
        // transcript alone. Reaching it satisfied the fold while the system prompt above still put
        // the whole prompt well over the window.
        List<String> transcript = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            transcript.add("System: entry " + i + " " + "x".repeat(200));
        }
        int perEntry = TranscriptCompactor.estimateTranscript(transcript, ai, size)
                       / transcript.size();
        settings.setKeepHeadEntries(0);
        settings.setKeepTailEntries(Math.max(2, (int) (settings.getTarget() * budget) / perEntry));

        compactor().compactIfNeeded(transcript, system);

        int prompt = com.eonmux.cadetcoder.ai.metrics.TokenEstimator.estimate(system)
                     + TranscriptCompactor.estimateTranscript(transcript, ai, size);
        assertThat(prompt)
                .as("a compaction that reports success has to have produced a prompt that fits")
                .isLessThanOrEqualTo(budget);
    }

    /**
     * A saving too small to be worth repeating is still the difference between a request and a 400.
     *
     * <p><b>The defect</b>: a fold reclaiming less than {@code MINIMUM_RECLAIM} was thrown away,
     * so the prompt went out exactly as it was -- over the window, with nothing said.</p>
     */
    @Test
    public void afoldThatBarelyHelpsIsStillAppliedWhenThePromptDoesNotOtherwiseFit() {
        settings.setKeepHeadEntries(6);
        settings.setKeepTailEntries(9);
        // A head that is most of the bulk: folding the rest away cannot reclaim a fifth of it, and
        // the prompt does not fit either way.
        List<String> transcript = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            transcript.add("System: head " + i + " " + "x".repeat(20_000));
        }
        for (int i = 0; i < 10; i++) {
            transcript.add("System: tail " + i + " " + "x".repeat(2_000));
        }
        int before = TranscriptCompactor.estimateTranscript(transcript, ai, size);

        TranscriptCompactor compactor = compactor();
        String              summary   = compactor.compactIfNeeded(transcript, "system");

        assertThat(TranscriptCompactor.estimateTranscript(transcript, ai, size))
                .as("what could be reclaimed was reclaimed rather than discarded")
                .isLessThan(before);
        assertThat(summary)
                .as("and the prompt that still does not fit is described as one that does not fit")
                .isNotNull()
                .contains("tokens of prompt against a limit of");
    }

    /**
     * When it cannot be made to fit, that is said in words rather than left to the provider.
     *
     * <p>A prompt over the window is a terminal 400 that ends the run. Answering it with
     * {@code null} -- which the caller reads as "nothing to report" -- meant the person watching
     * learned about it from the failure.</p>
     */
    @Test
    public void apromptThatCannotBeMadeToFitSaysSo() {
        settings.setKeepHeadEntries(6);
        settings.setKeepTailEntries(9);
        List<String> transcript = longTranscript(15);

        com.eonmux.cadetcoder.test.TestOutputCapture console =
                new com.eonmux.cadetcoder.test.TestOutputCapture();
        String said;
        try {
            compactor().compactIfNeeded(transcript, "system");
        } finally {
            said = console.getAllOutput();
            console.restore();
        }

        assertThat(said)
                .as("the prompt and the limit are both named, so the reader can tell which is wrong")
                .contains("Cannot make this request fit")
                .contains("tokens of prompt against a limit of")
                .contains("input window")
                .contains("ai.contextTokens");
    }

    /** Being over the trigger is ordinary; only being over the window is worth interrupting for. */
    @Test
    public void atranscriptThatStillFitsIsNotAnnouncedAsAFailure() {
        settings.setTrigger(0.05);
        settings.setKeepHeadEntries(1);
        settings.setKeepTailEntries(1);
        List<String> transcript = new ArrayList<>(List.of("System: one", "System: two"));

        com.eonmux.cadetcoder.test.TestOutputCapture console =
                new com.eonmux.cadetcoder.test.TestOutputCapture();
        String said;
        try {
            compactor().compactIfNeeded(transcript, "system");
        } finally {
            said = console.getAllOutput();
            console.restore();
        }

        assertThat(said).doesNotContain("Cannot make this request fit");
    }

    /**
     * The measurement names both numbers, because one of them is the answer.
     *
     * <p>"About 4,068 tokens over what the model will take" reads the same whether the session has
     * gone on too long or the window was never known. The pair says which: over a limit of 900,000
     * it is a long session, over a limit of 3,584 it is a limit that is wrong.</p>
     */
    @Test
    public void thepromptAndTheLimitAreBothNamed() {
        assertThat(PromptOverLimitNotice.measured(7_652, 3_584))
                .isEqualTo("about 7,652 tokens of prompt against a limit of 3,584");
    }

    @Test
    public void thelimitSaysWhereItCameFrom() {
        String said = new PromptOverLimitNotice(model.budget()).whereTheLimitComesFrom(
                new com.eonmux.cadetcoder.ai.ContextWindow.Window(
                        8_192, "assumed: no window is published for commandcode/deepseek-v4"),
                ai);

        assertThat(said)
                .contains("8,192-token input window")
                .contains("assumed: no window is published for commandcode/deepseek-v4")
                .contains("held back for the reply");
    }

    /** A window nobody published is a setting away from being right, and that is said first. */
    @Test
    public void whatToDoDependsOnWhereTheLimitCameFrom() {
        assertThat(PromptOverLimitNotice.whatToDoAboutIt(
                new com.eonmux.cadetcoder.ai.ContextWindow.Window(8_192, "assumed: no window is published for x/y")))
                .startsWith("Run '").contains("models context <tokens>");

        assertThat(PromptOverLimitNotice.whatToDoAboutIt(
                new com.eonmux.cadetcoder.ai.ContextWindow.Window(1_000_000, "published for deepseek/deepseek-v4-flash")))
                .startsWith("Start a new session");
    }

    /** The harness compacts at the same size, so both loops agree on when a prompt is too big. */
    @Test
    public void theTriggerIsItsShareOfTheBudget() {
        settings.setTrigger(0.5);

        assertThat(TranscriptCompactor.triggerTokens(model, settings))
                .isEqualTo((long) (0.5 * model.budget().tokens(ai)));
    }
    /** A restored session's opening, the run's request and reply, then many large steps. */
    private static List<String> aRunInARestoredSession(int sessionEntries, int steps) {
        List<String> transcript = new ArrayList<>();
        transcript.add("System: [Resumed session. The conversation so far follows.]");
        for (int i = 0; i < sessionEntries; i++) {
            transcript.add("AI: restored " + i + " " + "r".repeat(200));
        }
        transcript.add("System: [End of the resumed conversation. What follows is new.]");
        transcript.add("User request: rename the parser's entry point");
        transcript.add("LLM: ACTION_START read Parser.java ACTION_END");
        for (int i = 0; i < steps; i++) {
            transcript.add("System: step " + i + " " + "x".repeat(2_000));
        }
        return transcript;
    }

    /**
     * A fold in a restored session keeps the task of the run it belongs to.
     *
     * <p><b>The defect</b>: the head was counted from the start of the transcript, which in a
     * restored session is the restored conversation. The head kept the oldest restored entries, the
     * run's request sat in the middle, and the fold gave it up. The model went on with the end of
     * the work and no statement of what the work was for. The line that closes the restored
     * conversation went with it, so the run's own steps read as more of the old session.</p>
     */
    @Test
    public void afoldInArestoredSessionKeepsTheRunsRequest() {
        settings.setKeepHeadEntries(6);
        settings.setKeepTailEntries(9);
        List<String> transcript = aRunInARestoredSession(12, 40);
        int          session    = 14;

        String summary = TranscriptCompactor.forRun(session, session, model, settings)
                                            .compactIfNeeded(transcript, "system");

        assertThat(summary).isNotNull().contains("folded");
        assertThat(transcript)
                .as("the request, the reply to it, and the line that ends the restored conversation")
                .containsSubsequence("System: [End of the resumed conversation. What follows is new.]",
                                     "User request: rename the parser's entry point",
                                     "LLM: ACTION_START read Parser.java ACTION_END");
        assertThat(transcript.get(transcript.size() - 1)).startsWith("System: step 39 ");
    }

    /** The compactor follows the run's opening as one fold after another moves it. */
    @Test
    public void everyLaterFoldStillKeepsTheRunsRequest() {
        settings.setKeepHeadEntries(6);
        settings.setKeepTailEntries(9);
        List<String>        transcript = aRunInARestoredSession(12, 40);
        TranscriptCompactor compactor  = TranscriptCompactor.forRun(14, 14, model, settings);
        assertThat(compactor.compactIfNeeded(transcript, "system")).isNotNull();

        for (int i = 40; i < 80; i++) {
            transcript.add("System: step " + i + " " + "x".repeat(2_000));
        }
        assertThat(compactor.compactIfNeeded(transcript, "system")).isNotNull();

        assertThat(compactor.compactions()).isEqualTo(2);
        assertThat(transcript).contains("User request: rename the parser's entry point",
                                        "LLM: ACTION_START read Parser.java ACTION_END");
    }

    /** A head of nothing gives up the cache's prefix, not the task. */
    @Test
    public void aheadOfNothingStillKeepsTheTurnThatOpenedTheRun() {
        settings.setKeepHeadEntries(0);
        settings.setKeepTailEntries(3);
        List<String> transcript = new ArrayList<>();
        transcript.add("User request: make the build pass");
        transcript.add("LLM: ACTION_START run mvn ACTION_END");
        transcript.addAll(longTranscript(30));

        assertThat(TranscriptCompactor.forRun(0, 0, model, settings).compactIfNeeded(transcript, "system"))
                .as("the run has to have been folded for the case to say anything")
                .isNotNull()
                .contains("folded");
        assertThat(transcript.get(0)).isEqualTo("User request: make the build pass");
        assertThat(transcript.get(1)).isEqualTo("LLM: ACTION_START run mvn ACTION_END");
    }

    /**
     * The count a marker states is of everything it stands for, across folds.
     *
     * <p>A second fold gives up the first fold's marker with the rest. Counted as one entry, the
     * new marker said a handful of steps were left out when dozens were.</p>
     */
    @Test
    public void amarkerCountsWhatEarlierFoldsLeftOutToo() {
        settings.setKeepHeadEntries(2);
        settings.setKeepTailEntries(4);
        List<String>        transcript = longTranscript(30);
        TranscriptCompactor compactor  = compactor();
        compactor.compactIfNeeded(transcript, "system");
        transcript.addAll(longTranscript(30));
        compactor.compactIfNeeded(transcript, "system");

        java.util.regex.Pattern counted = java.util.regex.Pattern.compile("^System: \\[(\\d+) earlier");
        int stated = 0;
        int shown  = 0;
        for (String entry : transcript) {
            java.util.regex.Matcher marker = counted.matcher(entry);
            if (marker.find()) {
                stated += Integer.parseInt(marker.group(1));
            } else {
                shown++;
            }
        }
        assertThat(compactor.compactions()).isEqualTo(2);
        assertThat(stated + shown)
                .as("every entry the run wrote is either shown or counted by a marker")
                .isEqualTo(60);
    }
    /**
     * A turn a step sent of its own is kept, wherever in the run it came.
     *
     * <p>A chat opened without a request asks for one first, so the request arrives turns after
     * the run began, past the run's first turn.</p>
     */
    @Test
    public void entriesKeptOnTheWayAreKeptByEveryFold() {
        settings.setKeepHeadEntries(2);
        settings.setKeepTailEntries(3);
        List<String> transcript = longTranscript(10);
        transcript.add("User request: tidy the imports");
        transcript.add("LLM: ACTION_START read Main.java ACTION_END");
        TranscriptCompactor compactor = TranscriptCompactor.forRun(0, 0, model, settings);
        compactor.keepEntries(10, 12);
        transcript.addAll(longTranscript(30));

        assertThat(compactor.compactIfNeeded(transcript, "system")).isNotNull();
        transcript.addAll(longTranscript(30));
        assertThat(compactor.compactIfNeeded(transcript, "system")).isNotNull();

        assertThat(transcript).containsSubsequence("User request: tidy the imports",
                                                   "LLM: ACTION_START read Main.java ACTION_END");
    }

    /**
     * The turn being answered is kept whole, not only its newest entry.
     *
     * <p>A message the person sent while the step ran follows the step's prompt. Keeping only the
     * newest entry kept the message and could give up the prompt it was sent beside.</p>
     */
    @Test
    public void theTurnBeingAnsweredIsKeptWhole() {
        settings.setKeepHeadEntries(2);
        settings.setKeepTailEntries(3);
        List<String> transcript = longTranscript(40);
        int          turnFrom   = transcript.size();
        transcript.add("System: the step's output " + "o".repeat(2_000));
        transcript.add("Next prompt: decide the next step " + "p".repeat(2_000));
        transcript.add("User: also keep the old name as an alias");

        compactor().compactIfNeeded(transcript, "system", turnFrom);

        assertThat(transcript.subList(transcript.size() - 3, transcript.size()))
                .satisfiesExactly(
                        entry -> assertThat(entry).startsWith("System: the step's output "),
                        entry -> assertThat(entry).startsWith("Next prompt: decide the next step "),
                        entry -> assertThat(entry).isEqualTo("User: also keep the old name as an alias"));
    }
}
