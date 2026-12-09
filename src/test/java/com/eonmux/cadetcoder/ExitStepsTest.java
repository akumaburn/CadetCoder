package com.eonmux.cadetcoder;

import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

public class ExitStepsTest {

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
    public void aStepThatWorksSaysNothing() {
        AtomicBoolean ran = new AtomicBoolean();

        ExitSteps.step("do it", () -> ran.set(true));

        assertThat(ran).isTrue();
        assertThat(output.getStderr()).isEmpty();
    }

    @Test
    public void aStepThatFailsIsReportedAndDoesNotStopTheExit() {
        ExitSteps.step("save the session", () -> {
            throw new IllegalStateException("disk full");
        });

        assertThat(output.getStderr())
                .contains("Could not save the session on exit: java.lang.IllegalStateException: disk full");
    }

    @Test
    public void evenAnErrorInAStepIsReportedRatherThanEndingTheHook() {
        ExitSteps.step("report session metrics", () -> {
            throw new NoClassDefFoundError("gone");
        });

        assertThat(output.getStderr()).contains("Could not report session metrics on exit");
    }

    @Test
    public void theHookIsAThreadNotYetStarted() {
        Thread hook = ExitSteps.hook(() -> null);

        assertThat(hook.getState()).isEqualTo(Thread.State.NEW);
    }
}
