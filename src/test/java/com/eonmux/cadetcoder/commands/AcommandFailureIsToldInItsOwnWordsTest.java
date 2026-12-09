package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.config.LoggingConfig;
import com.eonmux.cadetcoder.error.FailureReporter;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.util.InterruptSignal;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A command that runs on its own thread reaches the registry wrapped, so that the failure can
 * cross back to the thread that asked for it. The person who ran the command reads the failure
 * itself: its message, and never the Java names of the wrapper or of the failure.
 */
public class AcommandFailureIsToldInItsOwnWordsTest {

    private static final String REASON = "The project index is locked by another run";

    private TestOutputCapture output;

    /** An interruptible command that fails with {@link #REASON}. */
    private static final class Failing implements CommandRegistry.InterruptibleCommand {

        @Override
        public int execute(String[] args) {
            throw new IllegalStateException(REASON);
        }

        @Override
        public String getDescription() {
            return "Fails";
        }

        @Override
        public String getUsage() {
            return "failing";
        }

        @Override
        public void setInterruptionContext(CommandRegistry.InterruptionContext context) {
            // Nothing to stop: the command ends at once.
        }
    }

    @Before
    public void setUp() {
        InterruptSignal.clear();
        output = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
        InterruptSignal.clear();
    }

    @Test(timeout = 10_000)
    public void theReasonIsShownWithoutJavaNames() {
        CommandRegistry registry = new CommandRegistry(new FailureReporter(new LoggingConfig()),
                                                       new QueuedMessages(request -> { }),
                                                       ManualTicker.standing());
        registry.register("failing", new Failing());

        int exitCode = registry.executeCommand("failing", new String[0]);

        assertThat(exitCode).isEqualTo(1);
        assertThat(output.getAllOutput())
                .contains(REASON)
                .doesNotContain("java.lang")
                .doesNotContain("CommandFailedException");
    }
}
