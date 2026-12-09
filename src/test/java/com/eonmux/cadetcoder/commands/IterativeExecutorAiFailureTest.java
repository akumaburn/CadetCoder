package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.net.LLMAuthException;
import com.eonmux.cadetcoder.net.LLMTransportException;
import com.eonmux.cadetcoder.net.ProviderExchange;
import com.eonmux.cadetcoder.test.StubbedProvider;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.util.ExitCode;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Regression tests for the reported defect: a chat/iterative run whose provider call fails
 * completely used to print "Command completed successfully" and exit 0, because the backend's error
 * text arrived as if it were the model's answer. A failed AI call must now end the run with a
 * non-zero exit code and an actionable message.
 *
 * <p>The code is {@link ExitCode#UNREACHABLE} rather than a plain failure, because nothing was
 * attempted: the request never arrived. {@code loop} reads that to tell a pass that failed from a
 * pass that never started.</p>
 */
public class IterativeExecutorAiFailureTest {

    private TestOutputCapture outputCapture;
    private IterativeCommand  mockCommand;
    private TestServices      services;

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
    public void authFailureFromTheProviderEndsTheRunWithANonZeroExitCode() throws Exception {
        failEveryRequestWith(new LLMAuthException(
                ProviderExchange.to("opencode-go", "deepseek-v4-flash", "https://example.invalid/v1")
                                .answered(403, "{\"type\":\"error\"}")));
        String[] args = {"frobnicate"};
        when(mockCommand.supportsIterativeExecution(args)).thenReturn(true);
        when(mockCommand.getInitialPrompt(args)).thenReturn("Frobnicate the widget");

        int exitCode = new IterativeExecutor(services.conversation()).execute(mockCommand, args);

        assertThat(exitCode).isEqualTo(ExitCode.UNREACHABLE);
        String output = outputCapture.getAllOutput();
        assertThat(output).contains("AI request failed")
                          .contains("HTTP 403")
                          .contains("The key was accepted");
        assertThat(output).doesNotContain("Command completed successfully");
    }

    @Test
    public void transportFailureReportsTheEndpointItCouldNotReach() throws Exception {
        failEveryRequestWith(new LLMTransportException("opencode-go", "deepseek-v4-flash",
                                                         "http://127.0.0.1:1/v1",
                                                         new java.net.ConnectException("Connection refused")));
        String[] args = {"frobnicate"};
        when(mockCommand.supportsIterativeExecution(args)).thenReturn(true);
        when(mockCommand.getInitialPrompt(args)).thenReturn("Frobnicate the widget");

        int exitCode = new IterativeExecutor(services.conversation()).execute(mockCommand, args);

        assertThat(exitCode).isEqualTo(ExitCode.UNREACHABLE);
        assertThat(outputCapture.getAllOutput()).contains("Cannot reach http://127.0.0.1:1/v1")
                                                .doesNotContain("Command completed successfully");
    }

    /** Builds the services over a provider whose every request fails with {@code failure}. */
    private void failEveryRequestWith(RuntimeException failure) {
        services = TestServices.answeredBy(StubbedProvider.failingWith(failure));
    }
}
