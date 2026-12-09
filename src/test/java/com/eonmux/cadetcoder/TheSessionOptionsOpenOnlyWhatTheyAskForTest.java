package com.eonmux.cadetcoder;

import com.eonmux.cadetcoder.session.SessionResumption;
import com.eonmux.cadetcoder.session.SessionStore;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import picocli.CommandLine;

import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@code --continue} and {@code --resume} open the session they name, and a run that gives neither
 * opens none: opening one reads and may rewrite {@code session.json}, which a run such as
 * {@code --version} must leave alone.
 */
public class TheSessionOptionsOpenOnlyWhatTheyAskForTest {

    private TestOutputCapture output;

    @Before
    public void setUp() {
        output = new TestOutputCapture();
    }

    @After
    public void tearDown() {
        output.restore();
    }

    @Test
    public void aRunThatAskedForNoSessionOpensNone() {
        SessionOptions         none     = CommandLine.populateCommand(new SessionOptions());
        Supplier<SessionStore> unopened = () -> {
            throw new AssertionError("no session was asked for, so none may be opened");
        };

        assertThat(none.open(unopened)).isEqualTo(SessionResumption.CARRY_ON);
    }

    @Test
    public void resumeOpensTheSessionItNames() {
        SessionOptions resume  = CommandLine.populateCommand(new SessionOptions(),
                                                             "--resume", "session-20250101-120000");
        SessionStore   session = mock(SessionStore.class);
        when(session.loadSessionById("session-20250101-120000")).thenReturn(true);

        assertThat(resume.open(() -> session)).isEqualTo(SessionResumption.CARRY_ON);
        verify(session).loadSessionById("session-20250101-120000");
    }
}
