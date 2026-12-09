package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.GitConfig;
import com.eonmux.cadetcoder.git.GitIntegration;
import com.eonmux.cadetcoder.testing.TestClock;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * The commit a file-changing command records once it has written.
 */
public class AutoCommitTest {

    private final GitIntegration          repository = mock(GitIntegration.class);
    private final GitConfig               settings   = new GitConfig();
    private final TestClock               clock      =
            TestClock.at(Instant.parse("2026-03-01T09:15:30Z"));
    private Optional<GitIntegration>      opened     = Optional.of(repository);

    @Test
    public void commitsTheTreeUnderTheConfiguredTemplate() throws Exception {
        settings.setAutoCommitEnabled(true);
        settings.setCommitMessageTemplate("cadet: {changeSummary}");

        recordWith("updated Main.java");

        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(repository).commitEverything(message.capture());
        assertThat(message.getValue()).isEqualTo("cadet: updated Main.java");
    }

    @Test
    public void theMessageNamesTheMomentOfTheCommit() throws Exception {
        settings.setAutoCommitEnabled(true);
        settings.setCommitMessageTemplate("cadet: {changeSummary} on {date} at {time}");

        recordWith("updated Main.java");

        verify(repository).commitEverything("cadet: updated Main.java on 2026-03-01 at 09:15:30");
    }

    @Test
    public void commitsNothingWhenAutoCommitIsOff() throws Exception {
        settings.setAutoCommitEnabled(false);

        recordWith("updated Main.java");

        verify(repository, never()).commitEverything(anyString());
    }

    /** The command that wrote the file is not failed for want of somewhere to commit it. */
    @Test
    public void commitsNothingWithoutARepository() {
        opened = Optional.empty();
        settings.setAutoCommitEnabled(true);

        assertThatCode(() -> recordWith("updated Main.java")).doesNotThrowAnyException();
    }

    private void recordWith(String summary) throws Exception {
        new AutoCommit(settings, () -> opened, clock).recordIfEnabled(summary);
    }
}
