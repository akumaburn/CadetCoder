package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.ai.CommandApproval;
import com.eonmux.cadetcoder.ai.RecentRequests;
import com.eonmux.cadetcoder.ai.SafetyCheck;
import com.eonmux.cadetcoder.ai.StandInAnswer;
import com.eonmux.cadetcoder.config.PermissionMode;
import com.eonmux.cadetcoder.config.SecurityConfig;
import com.eonmux.cadetcoder.security.PermissionModes;
import com.eonmux.cadetcoder.security.Safeguards;
import com.eonmux.cadetcoder.test.ModelStandIn;
import com.eonmux.cadetcoder.test.StubbedProvider;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.ui.OutputRouter;
import com.eonmux.cadetcoder.util.ExitCode;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The session's permission mode decides who answers an approval question, and nothing else.
 *
 * <p>{@code allow} lets through what needs approval, and puts what only the person may allow to
 * the person. {@code auto} lets the model approve, and puts what it does not approve to the
 * person. {@code read-only} refuses what changes the project. A mode the person chose in this
 * session outranks the one-run property, and a model cannot choose one.</p>
 */
public class ThePermissionModeDecidesWhoApprovesTest {

    /** A line whose program cannot be read from it, and which therefore needs approval. */
    private static final String[] UNREADABLE = {"$CADET_TEST_TOOL", "--version"};

    /**
     * The model, which gives the safety check's verdict where a test names one and fails to
     * answer anything else.
     */
    private final ModelStandIn model = new ModelStandIn(
            StubbedProvider.failing("no test here asks the model unless it says so"));

    private TestServices      services;
    private PermissionModes   modes;
    private TestOutputCapture output;
    private String            previousProperty;

    @Before
    public void setUp() {
        services = TestServices.answeredBy(model);
        modes    = services.services().permissions();
        SecurityConfig security = services.settings().getSecurity();
        security.setReadOnlyMode(false);
        security.setSandboxMode(false);
        security.setAllowRemoteExecution(true);
        security.setRequireConfirmation(true);
        security.setCommandApproval("ask");

        previousProperty = System.getProperty(CommandApproval.PROPERTY);
        System.setProperty(CommandApproval.PROPERTY, "manual");
        output = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
        if (previousProperty == null) {
            System.clearProperty(CommandApproval.PROPERTY);
        } else {
            System.setProperty(CommandApproval.PROPERTY, previousProperty);
        }
    }

    private int bash(OutputRouter router, String... command) {
        Safeguards  safeguards = services.services().safeguards();
        SafetyCheck check      = new SafetyCheck(
                services.completions(),
                new SafetyCheck.Evidence(safeguards.rules(), RecentRequests.NONE));
        try (MockedStatic<OutputRouter> routers = mockStatic(OutputRouter.class)) {
            routers.when(OutputRouter::getInstance).thenReturn(router);
            return new BashCommand(services.registry(), safeguards, check,
                                   ManualTicker.standing()).execute(command);
        }
    }

    private static OutputRouter aPersonWhoSaysYes() {
        OutputRouter router = mock(OutputRouter.class);
        when(router.canPrompt()).thenReturn(true);
        when(router.getConfirmation(anyString())).thenReturn(true);
        return router;
    }

    @Test
    public void allowRunsWhatNeedsApprovalWithoutAskingAnybody() {
        modes.choose(PermissionMode.ALLOW);
        OutputRouter router = aPersonWhoSaysYes();

        bash(router, UNREADABLE);

        verify(router, never()).getConfirmation(anyString());
        assertThat(output.getAllOutput()).contains("Running without review")
                                         .doesNotContain("Command blocked");
    }

    private static OutputRouter aPersonWhoSaysNo() {
        OutputRouter router = mock(OutputRouter.class);
        when(router.canPrompt()).thenReturn(true);
        when(router.getConfirmation(anyString())).thenReturn(false);
        return router;
    }

    private static OutputRouter nobodyThere() {
        OutputRouter router = mock(OutputRouter.class);
        when(router.canPrompt()).thenReturn(false);
        return router;
    }

    /** Runs a command under auto, with the safety check answering {@code verdict}. */
    private int bashJudged(OutputRouter router, String verdict, String... command) {
        modes.choose(PermissionMode.AUTO);
        model.answerWith(StubbedProvider.answering(verdict));
        return bash(router, command);
    }

    @Test
    public void allowPutsWhatOnlyThePersonMayAllowToThePerson() {
        modes.choose(PermissionMode.ALLOW);
        OutputRouter router = aPersonWhoSaysNo();

        int exit = bash(router, "rm", "-rf", "/tmp/cadet-permission-test");

        assertThat(exit).isEqualTo(ExitCode.INTERRUPTED);
        verify(router).getConfirmation(anyString());
        assertThat(output.getAllOutput()).contains("Only you can allow this")
                                         .doesNotContain("Running without review");
    }

    @Test
    public void autoPutsWhatTheSafetyCheckDeniesToThePerson() {
        OutputRouter router = aPersonWhoSaysNo();

        int exit = bashJudged(router, "DENY: it runs a program nobody can name", UNREADABLE);

        assertThat(exit).isEqualTo(ExitCode.INTERRUPTED);
        verify(router).getConfirmation(anyString());
        assertThat(output.getAllOutput())
                .contains("The safety check did not allow this: it runs a program nobody can name")
                .contains("The user declined this command")
                .doesNotContain("Command refused by the safety check");
    }

    @Test
    public void thePersonCanAllowWhatTheSafetyCheckDenied() {
        OutputRouter router = aPersonWhoSaysYes();

        bashJudged(router, "DENY: it runs a program nobody can name", UNREADABLE);

        verify(router).getConfirmation(anyString());
        assertThat(output.getAllOutput()).contains("and the user allowed it");
    }

    @Test
    public void autoRefusesWhatTheSafetyCheckDeniesOnlyWhereNobodyCanBeAsked() {
        OutputRouter router = nobodyThere();

        int exit = bashJudged(router, "DENY: it runs a program nobody can name", UNREADABLE);

        assertThat(exit).isEqualTo(1);
        verify(router, never()).getConfirmation(anyString());
        assertThat(output.getAllOutput()).contains("Command refused by the safety check")
                                         .contains("No one could be asked");
    }

    @Test
    public void autoAsksNobodyAboutWhatTheSafetyCheckAllows() {
        OutputRouter router = aPersonWhoSaysYes();

        bashJudged(router, "ALLOW: it prints a version", UNREADABLE);

        verify(router, never()).getConfirmation(anyString());
        assertThat(output.getAllOutput()).contains("Safety check allowed this command");
    }

    @Test
    public void askPutsTheQuestionToThePerson() {
        modes.choose(PermissionMode.ASK);
        OutputRouter router = aPersonWhoSaysYes();

        bash(router, "echo", "hi");

        verify(router).getConfirmation(anyString());
    }

    @Test
    public void readOnlyRefusesAcommand() {
        modes.choose(PermissionMode.READ_ONLY);

        int exit = bash(aPersonWhoSaysYes(), "echo", "hi");

        assertThat(exit).isEqualTo(1);
        assertThat(services.services().safeguards().readOnly().isEnabled()).isTrue();
        assertThat(output.getAllOutput()).contains("read-only mode is enabled");
    }

    @Test
    public void thePersonsChoiceOutranksTheOneRunProperty() {
        assertThat(CommandApproval.mode(modes)).isEqualTo(CommandApproval.Mode.MANUAL);

        modes.choose(PermissionMode.AUTO);

        assertThat(CommandApproval.mode(modes)).isEqualTo(CommandApproval.Mode.AUTO);
    }

    @Test
    public void allowAnswersAconfirmationWithoutAskingTheModel() {
        modes.choose(PermissionMode.ALLOW);

        StandInAnswer standIn =
                new StandInAnswer(modes, RecentRequests.NONE, services.completions());

        assertThat(standIn.ask("Apply these edits?", null, StandInAnswer.Question.CONFIRMATION))
                .hasValueSatisfying(answer -> assertThat(answer.text()).isEqualTo("yes"));
    }

    @Test
    public void shiftTabWalksEveryModeAndComesBack() {
        modes.choose(PermissionMode.AUTO);

        assertThat(modes.cycle()).isEqualTo(PermissionMode.ALLOW);
        assertThat(modes.cycle()).isEqualTo(PermissionMode.READ_ONLY);
        assertThat(modes.cycle()).isEqualTo(PermissionMode.ASK);
        assertThat(modes.cycle()).isEqualTo(PermissionMode.AUTO);
    }

    @Test
    public void aModelCannotChooseAmode() {
        modes.choose(PermissionMode.ASK);

        int exit = ModelDispatch.run("permissions",
                () -> new PermissionsCommand(modes).execute(new String[] {"allow"}));

        assertThat(exit).isEqualTo(ModelDispatch.REFUSED);
        assertThat(modes.current()).isEqualTo(PermissionMode.ASK);
    }

    @Test
    public void thePersonCanChooseAmodeAndSeeIt() {
        assertThat(new PermissionsCommand(modes).execute(new String[] {"allow"})).isZero();
        output.reset();
        assertThat(new PermissionsCommand(modes).execute(new String[0])).isZero();

        assertThat(modes.current()).isEqualTo(PermissionMode.ALLOW);
        assertThat(output.getAllOutput()).contains("Permission mode: allow (runs without asking)");
    }

    @Test
    public void aNameThatIsNotAmodeIsRefused() {
        assertThat(new PermissionsCommand(modes).execute(new String[] {"everything"})).isEqualTo(1);
        assertThat(output.getAllOutput()).contains("ask, auto, allow or read-only");
    }
}
