package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.ai.CommandApproval;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.ui.OutputRouter;
import com.eonmux.cadetcoder.util.ExitCode;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mockito.MockedStatic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A force push through {@code bash} is confirmed by the person, as {@code push --force} is.
 *
 * <h2>The defect</h2>
 *
 * <p>{@code push --force} asks the person every time, but {@code bash "git push --force"} went
 * through the ordinary approval. Under {@code security.commandApproval auto} that approval is the
 * model's, so a model could rewrite the remote's history by approving its own command. A person's
 * {@code bash -f} skipped the question as well.</p>
 *
 * <p>The command names a folder that does not exist, so even an approved run fails inside git and
 * never reaches a remote.</p>
 */
public class AforcePushThroughTheShellIsThePersonsToAllowTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private TestServices        services;
    private TestOutputCapture   output;
    private String              previousMode;
    private String              forcePush;

    @Before
    public void setUp() {
        output = new TestOutputCapture();
        output.startCapture();
        previousMode = System.getProperty(CommandApproval.PROPERTY);
        System.setProperty(CommandApproval.PROPERTY, "auto");
        services = TestServices.create();
        services.settings().getSecurity().setAllowRemoteExecution(true);
        services.settings().getSecurity().setRequireConfirmation(true);
        forcePush = "git -C " + folder.getRoot().toPath().resolve("missing") + " push --force origin main";
    }

    @After
    public void tearDown() {
        output.stopCapture();
        if (previousMode == null) {
            System.clearProperty(CommandApproval.PROPERTY);
        } else {
            System.setProperty(CommandApproval.PROPERTY, previousMode);
        }
    }

    private static OutputRouter aTerminal(boolean someoneIsThere, boolean answer) {
        OutputRouter router = mock(OutputRouter.class);
        when(router.canPrompt()).thenReturn(someoneIsThere);
        when(router.getConfirmation(anyString())).thenReturn(answer);
        return router;
    }

    private int run(OutputRouter router, boolean asTheModel, String... args) {
        BashCommand bash = services.command(BashCommand.class);
        try (MockedStatic<OutputRouter> routers = mockStatic(OutputRouter.class)) {
            routers.when(OutputRouter::getInstance).thenReturn(router);
            return asTheModel ? ModelDispatch.run("bash", () -> bash.execute(args))
                              : bash.execute(args);
        }
    }

    @Test
    public void underAutoTheModelsForcePushIsPutToThePerson() {
        OutputRouter router = aTerminal(true, false);

        int exitCode = run(router, true, forcePush);

        assertThat(exitCode).isNotZero();
        verify(router).getConfirmation(anyString());
        assertThat(output.getAllOutput()).doesNotContain("Safety check allowed");
    }

    @Test
    public void thePersonsBashForceDoesNotSkipTheQuestion() {
        OutputRouter router = aTerminal(true, false);

        int exitCode = run(router, false, "-f", forcePush);

        verify(router).getConfirmation(anyString());
        assertThat(exitCode).isEqualTo(ExitCode.INTERRUPTED);
        assertThat(output.getAllOutput()).as("the person said no, so it did not run")
                                         .contains("The user declined this command");
    }

    @Test
    public void withNobodyToAskAForcePushIsRefused() {
        OutputRouter router = aTerminal(false, true);

        int exitCode = run(router, true, forcePush);

        assertThat(exitCode).isNotZero();
        verify(router, never()).getConfirmation(anyString());
        assertThat(output.getAllOutput()).contains("nobody can be asked");
    }

    @Test
    public void onceThePersonSaysYesItRuns() {
        run(aTerminal(true, true), true, forcePush);

        assertThat(output.getAllOutput()).as("git itself was reached, and failed on the missing folder")
                                         .containsIgnoringCase("cannot change to");
    }
}
