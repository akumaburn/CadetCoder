package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.git.RepositoryContext;
import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.context.ContextEngine;
import com.eonmux.cadetcoder.jobs.JobRegistry;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A run that says it is done while jobs it started are still running is asked about them once.
 *
 * <h2>The defect</h2>
 *
 * <p>A run could start its jobs, do the work that did not depend on them, and declare the task
 * finished. The run then ended, the jobs went on, and their endings were announced to nobody:
 * nothing could resume a run when a job it had started ended. Asked once, the model chooses. It can
 * wait for the jobs whose results the answer needs, stop the ones it no longer needs, or say it is
 * done again and leave them running.</p>
 */
class ArunDoneWhileItsJobsRunIsAskedAboutThemTest {

    private final TestServices services = TestServices.create();
    /** The session's jobs, which the commands the services build ask about. */
    private final JobRegistry  jobs     = services.background().jobs();

    private static final File HERE = new File(System.getProperty("user.dir"));

    private TestOutputCapture output;

    @BeforeEach
    void setUp() {
        ai().setUberMode(false);
        output = new TestOutputCapture();
        output.startCapture();
    }

    @AfterEach
    void tearDown() {
        output.stopCapture();
        jobs.stopAll();
    }

    private AiConfig ai() {
        return services.settings().getAi();
    }

    /** What the challenge makes of {@code claim}, under these settings and the session's jobs. */
    private IterativeCommand.StepResult questioning(ChatContext context, String claim) {
        return CompletionChallenge.questioning(context, claim, ai(), jobs);
    }

    private static ChatContext chatAbout(String request) {
        ChatContext context = new ChatContext();
        context.setUserRequest(request);
        return context;
    }

    @Test
    void achatRunIsShownItsRunningJobsAndHowToWaitOrStopThem() throws Exception {
        jobs.start("sleep 30", "fit with cap 120", HERE);
        ChatContext context = chatAbout("fit both caps");

        IterativeCommand.StepResult asked = questioning(context, "SUCCESS: the fits are running");

        assertThat(asked).isNotNull();
        assertThat(asked.isComplete()).isFalse();
        assertThat(asked.getNextPrompt()).contains("j1").contains("fit with cap 120")
                                         .contains("job wait").contains("job stop");
    }

    @Test
    void sayingItIsDoneAgainLeavesTheSameJobsRunning() throws Exception {
        jobs.start("sleep 30", null, HERE);
        ChatContext context = chatAbout("fit");
        questioning(context, "SUCCESS: done");

        IterativeCommand.StepResult again = questioning(context, "SUCCESS: done");

        assertThat(again).isNull();
        assertThat(jobs.running()).hasSize(1);
    }

    @Test
    void ajobStartedAfterTheQuestionIsAskedAboutToo() throws Exception {
        jobs.start("sleep 30", null, HERE);
        ChatContext context = chatAbout("fit");
        questioning(context, "SUCCESS: done");
        jobs.start("sleep 30", "the second fit", HERE);

        IterativeCommand.StepResult asked = questioning(context, "SUCCESS: done");

        assertThat(asked).isNotNull();
        assertThat(asked.getNextPrompt()).contains("the second fit");
    }

    @Test
    void theQuestionSurvivesTheStepBoundary() throws Exception {
        jobs.start("sleep 30", null, HERE);
        ChatContext context = chatAbout("fit");
        questioning(context, "SUCCESS: done");

        ChatContext rebuilt = ChatContext.fromMap(context.toMap(), services.command(ChatCommand.class));

        assertThat(questioning(rebuilt, "SUCCESS: done")).isNull();
    }

    @Test
    void arunWithNoJobsRunningEndsAsBefore() {
        assertThat(questioning(chatAbout("x"), "SUCCESS: done")).isNull();
    }

    @Test
    void anAgentRunIsAskedInItsNextPromptAndOnlyOnce() throws Exception {
        jobs.start("sleep 30", "fit with cap 120", HERE);
        AgentCommand        agent   = services.command(AgentCommand.class);
        AgentState          state   = new AgentState("fit both caps", 0, ManualTicker.standing());
        Map<String, Object> context = new HashMap<>();

        assertThat(agent.questionedCompletion(state, context, "the fits are running")).isTrue();
        ContextEngine project = Mockito.mock(ContextEngine.class);
        assertThat(AgentPrompts.user(state, context, new AgentPrompts.Surroundings(
                project, new RepositoryContext(new Configuration().getGit()),
                services.background().notices())))
                .contains("fit with cap 120").contains("job wait").contains("job stop");

        assertThat(agent.questionedCompletion(state, context, "the fits are running")).isFalse();
    }
}
