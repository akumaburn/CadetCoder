package com.eonmux.cadetcoder;

import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * An interactive shell that cannot be built is reported once, by its reason, and the session the
 * person had is saved all the same; the invocation says it failed.
 */
public class AshellThatCannotStartIsReportedOnceAndTheSessionIsSavedTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private TestOutputCapture output;

    @Before
    public void setUp() {
        output = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
    }

    @Test
    public void aShellThatCannotBeBuiltIsReportedOnceAndTheSessionIsSaved() {
        Path           base     = folder.getRoot().toPath();
        TestServices   services = TestServices.create(base);
        services.session().addToConversationHistory("User: keep this");
        CommandFactory commands = mock(CommandFactory.class);
        when(commands.newShell()).thenThrow(new IllegalStateException("the terminal could not be opened"));

        int exitCode = new InvocationRun(services.services(), commands).startInteractiveMode();

        assertThat(exitCode).isEqualTo(1);
        verify(commands, times(1)).newShell();
        String said = output.getAllOutput();
        assertThat(said).contains("Failed to start the interactive shell: the terminal could not be opened")
                        .doesNotContain("IllegalStateException");
        assertThat(said.split("the terminal could not be opened", -1)).hasSize(2);
        assertThat(Files.exists(base.resolve("session.json"))).isTrue();
        assertThat(TestServices.create(base).session().getConversationHistory())
                .containsExactly("User: keep this");
    }
}
