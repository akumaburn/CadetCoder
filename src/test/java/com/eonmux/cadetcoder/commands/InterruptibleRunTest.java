package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.util.ExitCode;
import com.eonmux.cadetcoder.util.InterruptSignal;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class InterruptibleRunTest {

    /** A command that does one thing on its own thread and says how it ended. */
    private static final class OneShot implements CommandRegistry.InterruptibleCommand {

        private final java.util.function.IntSupplier body;
        private final AtomicReference<CommandRegistry.InterruptionContext> context = new AtomicReference<>();

        private OneShot(java.util.function.IntSupplier body) {
            this.body = body;
        }

        @Override
        public int execute(String[] args) {
            return body.getAsInt();
        }

        @Override
        public String getUsage() {
            return "one-shot";
        }

        @Override
        public void setInterruptionContext(CommandRegistry.InterruptionContext given) {
            context.set(given);
        }
    }

    /** The lines sent while a command runs; a command run here is sent none. */
    private final QueuedMessages queued = new QueuedMessages(request -> { });

    private TestOutputCapture output;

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

    @Test
    public void theCommandsOwnExitCodeIsReturned() {
        OneShot command = new OneShot(() -> 7);

        assertThat(InterruptibleRun.execute(command, new String[0], queued)).isEqualTo(7);
        assertThat(command.context.get()).as("the command was given a context").isNotNull();
        assertThat(command.context.get().isCompleted()).isTrue();
    }

    @Test
    public void whatTheCommandThrewIsRaisedOnTheCallersThreadWithItsCause() {
        IllegalStateException thrown = new IllegalStateException("boom");

        assertThatThrownBy(() -> InterruptibleRun.execute(new OneShot(() -> {
            throw thrown;
        }), new String[0], queued))
                .isInstanceOf(CommandFailedException.class)
                .hasCause(thrown)
                .hasMessageContaining("boom");
    }

    @Test (timeout = 10_000)
    public void aRequestToStopEndsTheWaitWithTheInterruptedCode() {
        InterruptSignal.request();
        CountDownLatch neverReleased = new CountDownLatch(1);
        OneShot command = new OneShot(() -> {
            try {
                neverReleased.await();
                return 0;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return 1;
            }
        });

        assertThat(InterruptibleRun.execute(command, new String[0], queued)).isEqualTo(ExitCode.INTERRUPTED);
        assertThat(command.context.get().isInterrupted()).isTrue();
        assertThat(output.getAllOutput()).contains("Command interrupted by user request");
    }

    @Test
    public void aFailedCommandRunThroughTheRegistryIsExitCodeOne() {
        CommandRegistry registry = TestServices.create().registry();
        registry.register("one-shot-test", new OneShot(() -> {
            throw new IllegalStateException("went wrong here");
        }));

        assertThat(registry.executeRegistered("one-shot-test", new String[0])).isEqualTo(1);
        assertThat(output.getAllOutput()).contains("went wrong here");
    }
}
