package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.session.SessionStore;
import com.eonmux.cadetcoder.test.TestOutputCapture;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Ending the shell saves the session and names it, and no step of the shutdown -- not even one
 * that fails with an {@link Error} -- stops the steps after it or reaches the caller.
 */
public class TheShellEndsCleanlyWhateverFailsTest {

    @Test
    public void aStepThatFailsWithAnErrorIsAbsorbed() {
        assertThatCode(() -> ShellExit.step("load a class", () -> {
            throw new NoClassDefFoundError("gone");
        })).doesNotThrowAnyException();
    }

    @Test
    public void aStepThatSucceedsIsRun() {
        AtomicBoolean ran = new AtomicBoolean();

        ShellExit.step("do something", () -> ran.set(true));

        assertThat(ran).isTrue();
    }

    @Test
    public void theSessionIsSavedAndNamed() {
        SessionStore sessions = mock(SessionStore.class);
        when(sessions.getCurrentSessionId()).thenReturn("abc123");
        TestOutputCapture output = new TestOutputCapture();

        try {
            ShellExit.shutDown(sessions);
        } finally {
            output.restore();
        }

        verify(sessions).saveSession();
        assertThat(output.getAllOutput()).contains("Session abc123 is kept")
                                         .contains("session resume abc123");
    }

    @Test
    public void aSaveThatFailsStillLetsTheSessionBeNamed() {
        SessionStore sessions = mock(SessionStore.class);
        doThrow(new IllegalStateException("disk full")).when(sessions).saveSession();

        assertThatCode(() -> ShellExit.shutDown(sessions)).doesNotThrowAnyException();

        verify(sessions, org.mockito.Mockito.atLeastOnce()).getCurrentSessionId();
    }

    @Test
    public void theConsoleCanBeRestoredWhenItWasNeverTaken() {
        assertThatCode(ShellExit::restoreConsole).doesNotThrowAnyException();
    }
}
