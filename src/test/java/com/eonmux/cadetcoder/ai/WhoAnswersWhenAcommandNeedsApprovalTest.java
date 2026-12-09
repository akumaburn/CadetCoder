package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.agents.WorkerPool;
import com.eonmux.cadetcoder.agents.WorkerRegistry;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.agents.WorkerTask;
import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.config.PerformanceConfig;
import com.eonmux.cadetcoder.config.SecurityConfig;
import com.eonmux.cadetcoder.jobs.BackgroundWork;
import com.eonmux.cadetcoder.jobs.JobRegistry;
import com.eonmux.cadetcoder.security.PermissionModes;
import com.eonmux.cadetcoder.security.SecurityValidator;
import com.eonmux.cadetcoder.test.StubbedProvider;
import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.testing.TestClock;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.timers.TimerRegistry;
import com.eonmux.cadetcoder.ui.OutputCapture;
import com.eonmux.cadetcoder.ui.OutputRouter;

import org.junit.After;
import org.junit.Test;
import org.mockito.MockedStatic;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * A command that needs approval is approved by somebody, and a silence is not approval.
 *
 * <h2>Why there is more than one mode</h2>
 *
 * <p>{@code manual} (also {@code ask}) asks the person at the terminal. That is no answer at all
 * inside a worker: a worker's output is collected rather than displayed, so its question reaches
 * nobody. {@code auto}, the default, asks the model instead, and {@code allow} asks nobody.</p>
 *
 * <h2>What the mode cannot do</h2>
 *
 * <p>Approve what the static screens refuse outright. Those refusals are about what a command does,
 * not about what could not be determined, and there is no question left in them to put to anybody.
 * See {@code SecurityValidator.CommandScreening}.</p>
 */
public class WhoAnswersWhenAcommandNeedsApprovalTest {

    /** Permission modes as a run starts with them, nobody having chosen one yet. */
    private final PermissionModes modes = new PermissionModes(new Configuration().getSecurity());

    /** A pool of workers whose ended scopes are disposed of in registers of the test's own. */
    private static WorkerPool aPool() {
        BackgroundWork background = new BackgroundWork(new TimerRegistry(TestClock.standing()), new JobRegistry(ManualTicker.standing()),
                                                       new WorkerRegistry());
        return new WorkerPool(new PerformanceConfig(), background::scopeEnded, ManualTicker.standing());
    }

    @After
    public void clearTheOverride() {
        System.clearProperty(CommandApproval.PROPERTY);
    }

    @Test
    public void thePropertyDecidesWhoIsAskedForThisRun() {
        System.setProperty(CommandApproval.PROPERTY, "auto");
        assertThat(CommandApproval.mode(modes)).isEqualTo(CommandApproval.Mode.AUTO);
        assertThat(CommandApproval.isAuto(modes)).isTrue();

        System.setProperty(CommandApproval.PROPERTY, "manual");
        assertThat(CommandApproval.mode(modes)).isEqualTo(CommandApproval.Mode.MANUAL);
        assertThat(CommandApproval.isAuto(modes)).isFalse();
    }

    @Test
    public void theModelAnswersWhenNobodyHasSaidOtherwise() {
        // The shipped default: a separate request to the model decides, and the person can
        // choose ask with Shift+Tab, /permissions or security.commandApproval.
        System.clearProperty(CommandApproval.PROPERTY);
        assertThat(CommandApproval.mode(modes)).isEqualTo(CommandApproval.Mode.AUTO);
    }

    @Test
    public void aClearedSettingMeansTheShippedDefault() {
        SecurityConfig security = new Configuration().getSecurity();
        security.setCommandApproval("ask");
        security.setCommandApproval("  ");

        assertThat(security.getCommandApproval()).isEqualTo("auto");
    }

    @Test
    public void aSpellingNobodyRecognisesIsReadAsManual() {
        // The permissive answer must never be the one a typo falls into.
        System.setProperty(CommandApproval.PROPERTY, "automatic-ish");
        assertThat(CommandApproval.mode(modes)).isEqualTo(CommandApproval.Mode.MANUAL);
    }

    @Test
    public void theVerdictIsTheFirstThingTheReplySays() {
        assertThat(SafetyCheck.read("ALLOW: it only reads files").allowed()).isTrue();
        assertThat(SafetyCheck.read("allow: counts tests").allowed()).isTrue();
        assertThat(SafetyCheck.read("DENY: it deletes the build directory").allowed()).isFalse();
        assertThat(SafetyCheck.read("**ALLOW**: it lists files").allowed()).isTrue();
        assertThat(SafetyCheck.read("- DENY: it writes outside the project").allowed()).isFalse();
    }

    @Test
    public void theReasonGivenIsCarriedBackWithTheVerdict() {
        assertThat(SafetyCheck.read("DENY: it rewrites git history").reason())
                .isEqualTo("it rewrites git history");
        assertThat(SafetyCheck.read("ALLOW").reason()).isEqualTo("no reason given");
    }

    @Test
    public void aReplyThatDiscussesTheCommandInsteadOfDecidingIsARefusal() {
        // A model that weighs it up uses both words while it does. Reading whichever appeared
        // anywhere would be reading the deliberation rather than the conclusion, and the conclusion
        // is the only part that is consent.
        CommandApproval.Decision weighed = SafetyCheck.read(
                "This could be allowed, though I would deny anything that touched /etc.\nALLOW: fine");

        assertThat(weighed.allowed()).isFalse();
        assertThat(weighed.reason()).contains("did not answer with ALLOW or DENY");
    }

    @Test
    public void nothingSaidIsNothingApproved() {
        assertThat(SafetyCheck.read(null).allowed()).isFalse();
        assertThat(SafetyCheck.read("").allowed()).isFalse();
        assertThat(SafetyCheck.read("   ").allowed()).isFalse();
    }

    @Test
    public void nobodyCanBeAskedFromInsideAworker() {
        // A worker's output is collected into a transcript nobody is watching as it is written, so
        // the terminal being able to prompt says nothing about whether the question would be seen.
        List<Boolean> answered = new ArrayList<>();
        try (MockedStatic<OutputRouter> routers = mockStatic(OutputRouter.class)) {
            OutputRouter router = mock(OutputRouter.class);
            when(router.canPrompt()).thenReturn(true);
            routers.when(OutputRouter::getInstance).thenReturn(router);

            aPool().run(List.of(new WorkerTask(1, "anything", "")), 0, null, (task, steps) -> {
                answered.add(CommandApproval.aPersonCanBeAsked());
                return 0;
            });
        }

        assertThat(answered).containsExactly(false);
    }

    @Test
    public void thePersonWatchingAnAgentStepCanStillBeAsked() {
        // An agent step collects its output too, so the model can read what a command said. The
        // user is sitting in front of the run. Reading the collection itself as "nobody is there"
        // refused every unscreened command of every agent run without asking anyone.
        try (MockedStatic<OutputRouter> routers = mockStatic(OutputRouter.class)) {
            OutputRouter router = mock(OutputRouter.class);
            when(router.canPrompt()).thenReturn(true);
            routers.when(OutputRouter::getInstance).thenReturn(router);

            OutputCapture.collectInto(text -> { },
                    () -> assertThat(CommandApproval.aPersonCanBeAsked()).isTrue());
        }
    }

    @Test
    public void theQuestionGoesToTheScreenRatherThanIntoTheStepsTranscript() {
        List<String> stepSaid = new ArrayList<>();
        try (MockedStatic<OutputRouter> routers = mockStatic(OutputRouter.class)) {
            OutputRouter router = mock(OutputRouter.class);
            when(router.canPrompt()).thenReturn(true);
            when(router.getConfirmation(anyString())).thenReturn(true);
            routers.when(OutputRouter::getInstance).thenReturn(router);

            boolean[] allowed = {false};
            OutputCapture.collectInto(stepSaid::add,
                    () -> allowed[0] = CommandApproval.askThePerson("ls -la", "it cannot be read"));

            assertThat(allowed[0]).isTrue();
        }

        assertThat(stepSaid)
                .as("a question filed into the transcript is a question nobody was shown")
                .noneMatch(line -> line.contains("could not be checked"));
    }

    @Test
    public void aWorkerIsNotAskedAndIsNotApproved() {
        List<Boolean> answered = new ArrayList<>();
        try (MockedStatic<OutputRouter> routers = mockStatic(OutputRouter.class)) {
            OutputRouter router = mock(OutputRouter.class);
            when(router.canPrompt()).thenReturn(true);
            when(router.getConfirmation(anyString())).thenReturn(true);
            routers.when(OutputRouter::getInstance).thenReturn(router);

            aPool().run(List.of(new WorkerTask(1, "anything", "")), 0, null, (task, steps) -> {
                answered.add(CommandApproval.askThePerson("ls -la", "it cannot be read"));
                return 0;
            });
        }

        assertThat(answered).containsExactly(false);
    }

    @Test
    public void thereIsNothingToApproveWithoutACommand() {
        // A model that allows everything, so a refusal can only be the check's own.
        SafetyCheck check = new SafetyCheck(
                TestServices.answeredBy(StubbedProvider.answering("ALLOW: anything goes")).completions(),
                new SafetyCheck.Evidence(new SecurityValidator(new SecurityConfig()),
                                         RecentRequests.NONE));

        assertThat(check.judge(null, null, null).allowed()).isFalse();
        assertThat(check.judge("  ", null, null).allowed()).isFalse();
    }

    /** The check fails closed: any failure to complete it is a denial, which goes to the person. */
    @Test
    public void aCheckThatBreaksIsADenialToldByItsReason() {
        CompletionService completions = mock(CompletionService.class);
        when(completions.completeUnrecorded(any(PromptData.class)))
                .thenThrow(new UnsupportedOperationException("the provider sent no body"));
        SafetyCheck check = new SafetyCheck(completions,
                new SafetyCheck.Evidence(new SecurityValidator(new SecurityConfig()),
                                         RecentRequests.NONE));

        CommandApproval.Decision decision = check.judge("ls -la", null, null);

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.reason())
                .isEqualTo("the safety check could not be completed: the provider sent no body");
    }

    /** A stand-in that cannot reach the model gives no answer, rather than ending the step. */
    @Test
    public void aModelThatCannotBeAskedGivesNoAnswerForThePerson() {
        CompletionService completions = mock(CompletionService.class);
        when(completions.completeUnrecorded(any(PromptData.class)))
                .thenThrow(new NullPointerException());
        StandInAnswer standIn = new StandInAnswer(modes, RecentRequests.NONE, completions);

        assertThat(standIn.ask("Which file?", null, StandInAnswer.Question.OPEN)).isEmpty();
    }

    /** A question that cannot be put has not been answered yes. */
    @Test
    public void aQuestionThatCannotBePutIsAnsweredNo() {
        try (MockedStatic<OutputRouter> routers = mockStatic(OutputRouter.class)) {
            OutputRouter router = mock(OutputRouter.class);
            when(router.canPrompt()).thenReturn(true);
            when(router.getConfirmation(anyString()))
                    .thenThrow(new IllegalStateException("the shell stopped while asking"));
            routers.when(OutputRouter::getInstance).thenReturn(router);

            assertThat(CommandApproval.askThePerson("ls -la", "it cannot be read")).isFalse();
        }
    }
}
