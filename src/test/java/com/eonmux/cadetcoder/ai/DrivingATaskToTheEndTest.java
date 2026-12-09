package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.config.ConfigOverrides;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.prompts.PromptTemplateEngine;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Uber mode: what changes when a run has to finish rather than stop.
 *
 * <p><b>The defect</b>: a run ends when the model says it is finished, and the model says so from
 * inside the same context that decided what finished meant. The parts of a request that get left
 * behind are the parts that were never taken in, so they are absent from the closing summary too --
 * which makes a run that did two thirds of the work look exactly like one that did all of it.</p>
 *
 * <p><b>What is locked here</b>: that the mode is off unless it is asked for, since it spends the
 * user's tokens on work they may consider done; that the directive reaches an agentic prompt only
 * while it is on, and is appended rather than prepended so it qualifies the contract above it; that
 * a run is told to expand its request into a comprehensive plan before any work, and that the first
 * closing question accounts for every item of that plan -- so partial work is named rather than
 * buried; that a run that has answered every question in a row is believed, so a model that would
 * always find one more thing cannot hold a run open for ever; and that a challenge names the request
 * and quotes the claim, because a model asked whether it is "really done" agrees and a model asked
 * whether a named claim holds has to look.</p>
 */
public class DrivingATaskToTheEndTest {

    /** A base directory with no prompts of the person's own, so the shipped directive is read. */
    @Rule
    public final TemporaryFolder baseDir = new TemporaryFolder();

    private final AiConfig ai = new AiConfig();

    private PromptTemplateEngine prompts;

    @Before
    public void setUp() {
        prompts = new PromptTemplateEngine(baseDir.getRoot().toPath());
    }

    private void turn(boolean on) {
        ai.setUberMode(on);
    }

    /** It costs turns against someone else's tokens, so it is asked for and never assumed. */
    @Test
    public void itIsOffUnlessItIsAskedFor() {
        assertThat(new Configuration().getAi().isUberMode()).isFalse();
    }

    @Test
    public void theDirectiveReachesAPromptOnlyWhileTheModeIsOn() {
        turn(false);
        assertThat(UberMode.directive(ai, prompts)).isEmpty();
        assertThat(UberMode.applyTo("the command's own contract", ai, prompts)).isEqualTo("the command's own contract");

        turn(true);
        assertThat(UberMode.directive(ai, prompts)).isNotEmpty();
        assertThat(UberMode.applyTo("the command's own contract", ai, prompts))
                .startsWith("the command's own contract")
                .contains(UberMode.directive(ai, prompts));
    }

    /** An instruction that qualifies another one has to be read after it, not before it. */
    @Test
    public void theDirectiveIsAppendedSoItQualifiesTheContractAboveIt() {
        turn(true);
        String composed = UberMode.applyTo("ACTION_START ... ACTION_END", ai, prompts);
        assertThat(composed.indexOf("ACTION_START"))
                .isLessThan(composed.indexOf(UberMode.directive(ai, prompts)));
    }

    @Test
    public void acommandWithNoContractOfItsOwnStillGetsTheDirective() {
        turn(true);
        assertThat(UberMode.applyTo("", ai, prompts)).isEqualTo(UberMode.directive(ai, prompts));
        assertThat(UberMode.applyTo(null, ai, prompts)).isEqualTo(UberMode.directive(ai, prompts));
    }

    /**
     * A run that has answered every question in a row is let go.
     *
     * <p>Otherwise "is it really finished?" would be asked of the answer to itself and the run
     * would have no way to end at all. What makes the questioning unbounded is not that the count
     * never reaches the end -- it is that doing any work sends it back to the start.</p>
     */
    @Test
    public void arunThatHasAnsweredEveryQuestionInArowIsBelieved() {
        turn(true);

        for (int answered = 0; answered < UberMode.questionCount(); answered++) {
            assertThat(UberMode.shouldQuestion(answered, ai)).isTrue();
        }
        assertThat(UberMode.shouldQuestion(UberMode.questionCount(), ai)).isFalse();
        assertThat(UberMode.shouldQuestion(UberMode.questionCount() + 7, ai)).isFalse();
    }

    @Test
    public void nothingIsQuestionedWhileTheModeIsOff() {
        turn(false);
        assertThat(UberMode.shouldQuestion(0, ai)).isFalse();
    }

    @Test
    public void achallengeNamesTheRequestAndQuotesTheClaim() {
        String challenge = UberMode.challenge(1,
                                              UberMode.Claim.unplanned("add a retry to the uploader",
                                                                       "SUCCESS: added the retry"),
                                              "reply SUCCESS: again to end the run");

        assertThat(challenge).contains("add a retry to the uploader");
        assertThat(challenge).contains("SUCCESS: added the retry");
        assertThat(challenge).contains("reply SUCCESS: again to end the run");
        assertThat(challenge.indexOf("add a retry to the uploader"))
                .isLessThan(challenge.indexOf("SUCCESS: added the retry"));
    }

    /**
     * The second question has to be a different question. Asked the first one twice, a model gives
     * the first answer twice -- it has already checked the plan against its own account of the work
     * and found them to agree.
     */
    @Test
    public void thesecondQuestionAsksSomethingTheFirstDidNot() {
        assertThat(UberMode.questionFor(2)).isNotEqualTo(UberMode.questionFor(1));
        assertThat(UberMode.questionFor(2)).contains("actually changed");
        assertThat(UberMode.questionFor(3)).isEqualTo(UberMode.questionFor(2));
    }

    /**
     * The first question checks the work against the plan the run expanded the request into, and
     * refuses the two ways work gets left short: an item half done, and an item answered with a
     * description of the work instead of the work. Stopping there is named for what it is, so a
     * run cannot rebrand an early exit as a completion.
     */
    @Test
    public void thefirstQuestionChecksEveryItemOfThePlanAndRejectsPartialWork() {
        String first = UberMode.questionFor(1);

        assertThat(first).contains("comprehensive plan");
        assertThat(first).contains("original");
        // A run that skipped the plan cannot dodge the check by having skipped it.
        assertThat(first).contains("make it now");
        assertThat(first).contains("partly done");
        assertThat(first).contains("only described");
        assertThat(first).contains("early exit");
        assertThat(first).contains("every item of the plan is done and verified");
    }

    /** The plan is demanded before any work, in the prompt the whole run is driven by. */
    @Test
    public void thedirectiveExpandsTheRequestIntoAPlanBeforeAnyWork() {
        turn(true);
        String directive = UberMode.directive(ai, prompts);

        assertThat(directive).contains("Plan before you work");
        assertThat(directive).contains("comprehensive plan");
        assertThat(directive).contains("Before the first action");
        assertThat(directive.indexOf("Plan before you work"))
                .as("the plan comes before the account of finishing it")
                .isLessThan(directive.indexOf("Finished means"));
        assertThat(directive).contains("exited early");
    }

    @Test
    public void achallengeSurvivesKnowingNeitherTheRequestNorTheClaim() {
        assertThat(UberMode.challenge(1, UberMode.Claim.unplanned(null, null), null))
                .isEqualTo(UberMode.questionFor(1));
        assertThat(UberMode.challenge(1, UberMode.Claim.unplanned("  ", "  "), "  "))
                .isEqualTo(UberMode.questionFor(1));
    }

    @Test
    public void thesettingIsReachableByNameAndRefusesWhatIsNotAnAnswer() {
        Configuration config = new Configuration();

        ConfigOverrides.apply(config, "ai.uberMode", "true");
        assertThat(config.getAi().isUberMode()).isTrue();

        assertThatThrownBy(() -> ConfigOverrides.apply(new Configuration(), "ai.uberMode", "sure"))
                .isInstanceOf(IllegalArgumentException.class);
        // Reading a setting has always ignored case, so writing one does too: the tool used to
        // refuse "ai.ubermode" by naming the setting it had just printed under that spelling.
        Configuration byLowerCase = new Configuration();
        ConfigOverrides.apply(byLowerCase, "ai.ubermode", "true");
        assertThat(byLowerCase.getAi().isUberMode()).isTrue();
    }
}
