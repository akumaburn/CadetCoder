package com.eonmux.cadetcoder.resume;

import com.eonmux.cadetcoder.jobs.BackgroundWork;
import com.eonmux.cadetcoder.session.ResumePoint;
import com.eonmux.cadetcoder.session.SessionStore;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestClock;
import com.eonmux.cadetcoder.testing.TestServices;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A run that saves its resume point after the user moved on saves nothing.
 *
 * <p>An interrupted command gets a short time to end, and the shell then takes the next command
 * while the old one may still be on its way out. Its save came after the new command started, and
 * put a stale point over the new command's own, or into a session the user had switched to.</p>
 */
public class AlateSaveDoesNotReplaceWhatCameAfterItTest {

    private TestOutputCapture output;
    private SessionStore      sessions;
    private BackgroundWork    background;

    @Before
    public void setUp() {
        TestServices services = TestServices.create();
        sessions   = services.session();
        background = services.background();
        output     = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
    }

    private static ResumePoint aChat(String request) {
        return ResumePoint.chat(List.of(request), new ResumePoint.Chat(request, List.of(), 0),
                                TestClock.standing());
    }

    @Test
    public void aRunThatSavesAfterANewerRunStartedSavesNothing() {
        ResumeScope older = ResumeScope.open(sessions, background);
        older.close();
        try (ResumeScope newer = ResumeScope.open(sessions, background)) {
            newer.stopped(aChat("the newer run"));
        }

        older.stopped(aChat("the older run"));

        assertThat(sessions.getResumePoint())
                .map(point -> point.chat().request())
                .contains("the newer run");
    }

    @Test
    public void aRunThatSavesAfterTheSessionChangedSavesNothing() {
        try (ResumeScope scope = ResumeScope.open(sessions, background)) {
            sessions.startNewSession();
            scope.stopped(aChat("a run of the earlier session"));
        }

        assertThat(sessions.getResumePoint()).isEmpty();
    }

    @Test
    public void aRunThatSavesInTimeSavesItsPoint() {
        try (ResumeScope scope = ResumeScope.open(sessions, background)) {
            scope.stopped(aChat("the run"));
        }

        assertThat(sessions.getResumePoint()).isPresent();
    }

    @Test
    public void aRunOverAnotherSessionStoreDoesNotMakeThisOneLate() throws InterruptedException {
        TestServices other = TestServices.create();
        try (ResumeScope scope = ResumeScope.open(sessions, background)) {
            // Opened on a thread of its own, so it is an outermost run and not one inside this.
            Thread elsewhere = new Thread(
                    () -> ResumeScope.open(other.session(), other.background()).close());
            elsewhere.start();
            elsewhere.join();

            scope.stopped(aChat("the run"));
        }

        assertThat(sessions.getResumePoint())
                .map(point -> point.chat().request())
                .contains("the run");
    }
}
