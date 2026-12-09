package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.util.InterruptSignal;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A fetch that has already been taken back does not open a connection.
 *
 * <p><b>The defect</b>: webfetch declared itself interruptible and then never asked. Pressing stop
 * left it dialling the URL, following up to five redirects and reading the body to completion --
 * every one of them after the user had been told it had stopped.</p>
 */
class AfetchTakenBackNeverDialsOutTest {

    /**
     * A page on this machine that nothing serves: a fetch that starts fails at once, and none of
     * them leaves the machine.
     */
    private static final String NOWHERE = "http://127.0.0.1:" + aClosedPort() + "/page";

    private TestOutputCapture output;

    private static int aClosedPort() {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        } catch (IOException unbindable) {
            throw new UncheckedIOException(unbindable);
        }
    }

    @BeforeEach
    void setUp() {
        output = new TestOutputCapture();
        output.startCapture();
        InterruptSignal.clear();
    }

    @AfterEach
    void tearDown() {
        InterruptSignal.clear();
        output.stopCapture();
    }

    private static WebFetchCommand fetch() {
        return TestServices.create().command(WebFetchCommand.class);
    }

    private static Map<String, Object> aFetchAboutToStart() {
        Map<String, Object> context = new HashMap<>();
        context.put("step", "fetch_content");
        context.put("url", NOWHERE);
        context.put("timeoutSec", 5);
        context.put("prompt", "summarise it");
        return context;
    }

    @Test
    void aFetchAlreadyTakenBackIsNotStarted() {
        InterruptSignal.request();

        IterativeCommand.StepResult result =
                fetch().executeStep(new String[] {NOWHERE},
                                    aFetchAboutToStart(), null);

        assertThat(result.isInterrupted())
                .as("taken back, not failed")
                .isTrue();
        assertThat(result.isError()).isFalse();
        assertThat(output.getAllOutput())
                .as("nothing was dialled")
                .doesNotContain("Fetching content from");
    }

    @Test
    void aFetchNobodyStoppedIsStarted() {
        IterativeCommand.StepResult result =
                fetch().executeStep(new String[] {NOWHERE},
                                    aFetchAboutToStart(), null);

        assertThat(result.isInterrupted()).isFalse();
        assertThat(output.getAllOutput())
                .as("it got as far as trying, which is the point")
                .contains("Fetching content from");
    }

    @Test
    void afetchTheUserDeclinedIsTakenBackRatherThanFailed() {
        Map<String, Object> context = aFetchAboutToStart();
        context.put("step", "await_confirmation");

        IterativeCommand.StepResult result =
                fetch().executeStep(new String[] {NOWHERE},
                                    context, "no");

        assertThat(result.isInterrupted()).isTrue();
        assertThat(result.isError())
                .as("the user said no; nothing went wrong")
                .isFalse();
    }
}
