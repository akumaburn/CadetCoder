package com.eonmux.cadetcoder.session;

import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.timers.AgentTimer;
import com.eonmux.cadetcoder.timers.TimerRegistry;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Drawing a line under a conversation draws it under the reminders too.
 *
 * <p><b>The defect</b>: a timer belongs to the run that set it -- it says "check whether the build
 * finished", and what that means is only legible beside the conversation it came from. The process
 * keeps one register of timers, keyed by scope, and everything the person at the terminal drives
 * shares one scope, so {@code session new} and {@code session resume} left every standing timer running. The
 * new conversation was then interrupted by check-ins about work it had never heard of, counted
 * against a limit it had not set, and could not cancel without ids it had never been shown.</p>
 */
public class AnewSessionDoesNotInheritTheLastOnesRemindersTest {

    private static final Duration EVERY_MINUTE = Duration.ofMinutes(1);

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private TestServices  services;
    private TimerRegistry timers;

    @Before
    public void setUp() throws Exception {
        Path baseDir = tempFolder.getRoot().toPath();
        Files.createDirectories(baseDir.resolve("sessions"));

        services = TestServices.create(baseDir);
        timers   = services.background().timers();
    }

    private void aReminderIsStanding() {
        timers.create("check whether the build finished", EVERY_MINUTE,
                      AgentTimer.UNLIMITED, Instant.now());
        assertThat(timers.active()).hasSize(1);
    }

    @Test
    public void startingAnewSessionStopsTheRemindersTheOldOneLeft() {
        SessionStore sessions = services.session();
        aReminderIsStanding();

        sessions.startNewSession();

        assertThat(timers.active())
                .as("the conversation that set it is over, so nobody can read what it means")
                .isEmpty();
    }

    @Test
    public void reopeningAnEarlierSessionStopsThemToo() {
        SessionStore sessions = services.session();
        // Something in it, because a session that holds nothing is not kept to be reopened.
        sessions.addUserRequest("earlier work");
        String         first    = sessions.getCurrentSessionId();
        sessions.startNewSession();
        aReminderIsStanding();

        assertThat(sessions.loadSessionById(first)).isTrue();

        assertThat(timers.active()).isEmpty();
    }
}
