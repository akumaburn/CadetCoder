package com.eonmux.cadetcoder.git;

import com.eonmux.cadetcoder.testing.TestClock;
import org.junit.Test;

import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every placeholder is substituted, wherever the message is rendered from.
 *
 * <p>Three call sites each substituted a different one. The shipped default is
 * {@code "Auto-commit on {date}"} and the two edit commands replaced only {@code {changeSummary}},
 * so every commit they made was titled, literally, <em>Auto-commit on {date}</em>.</p>
 */
public class CommitMessageTest {

    /** When the commits in these tests are made, read in UTC. */
    private final TestClock clock = TestClock.at(Instant.parse("2026-03-01T09:15:30Z"));

    @Test
    public void theShippedDefaultRendersADateAndNotItsPlaceholder() {
        String message = CommitMessage.render(CommitMessage.DEFAULT_TEMPLATE, "edited Foo.java", clock);

        assertThat(message)
                .as("this is the message the edit commands were actually producing")
                .isEqualTo("Auto-commit on 2026-03-01");
    }

    @Test
    public void aTemplateNamingTheChangeSummaryGetsOne() {
        assertThat(CommitMessage.render("cadet: {changeSummary}", "edited Foo.java", clock))
                .isEqualTo("cadet: edited Foo.java");
    }

    @Test
    public void aCallerWithNoChangeSummaryDoesNotLeaveThePlaceholderInTheHistory() {
        assertThat(CommitMessage.render("cadet {changeSummary} on {date}", null, clock))
                .isEqualTo("cadet  on 2026-03-01");
    }

    @Test
    public void everyPlaceholderIsSubstitutedRegardlessOfWhichCallerRenders() {
        String message = CommitMessage.render("{date} {time} {changeSummary}", "work", clock);

        assertThat(message).isEqualTo("2026-03-01 09:15:30 work");
    }

    @Test
    public void theDateAndTimeAreTheClocksOwnLocalTime() {
        TestClock nearMidnight = TestClock.at(Instant.parse("2026-03-01T23:30:00Z"));

        assertThat(CommitMessage.render("{date} {time}", null,
                                        nearMidnight.withZone(ZoneOffset.ofHours(2))))
                .isEqualTo("2026-03-02 01:30:00");
    }

    @Test
    public void aMissingTemplateFallsBackRatherThanFailingTheCommit() {
        assertThat(CommitMessage.render(null, "work", clock)).isEqualTo("Auto-commit on 2026-03-01");
        assertThat(CommitMessage.render("   ", "work", clock)).isEqualTo("Auto-commit on 2026-03-01");
    }

    /** git refuses an empty message, and an edit that already succeeded should not fail for it. */
    @Test
    public void aTemplateThatRendersToNothingStillProducesAMessage() {
        assertThat(CommitMessage.render("{changeSummary}", null, clock))
                .isEqualTo("Auto-commit on 2026-03-01");
    }
}
